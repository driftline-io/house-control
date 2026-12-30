import Foundation

/// Sort order for entity list tabs (Climate, Covers, Devices). Defaults to most recently used first.
public enum TabSortMode: String, CaseIterable, Equatable, Hashable, Sendable {
    case recent = "recent"
    case alpha = "alpha"

    public var label: String {
        switch self {
        case .recent: return "Recent"
        case .alpha: return "A–Z"
        }
    }

    public func next() -> TabSortMode {
        self == .recent ? .alpha : .recent
    }

    public static func fromPref(_ raw: String?) -> TabSortMode {
        raw.flatMap(TabSortMode.init(rawValue:)) ?? .recent
    }
}

public enum TabSort {
    private static let invalidStates: Set<String> = ["", "unavailable", "unknown"]

    /// Extracts each entity's *real* most-recently-used epoch timestamp (seconds) from Home Assistant's
    /// `history/history_during_period` response, ignoring hardware/MQTT reconnect blips.
    public static func extractRealLastUsedFromHistory(
        queriedIds: [String],
        history: [String: [JSONObject]]
    ) -> [String: Double] {
        var out: [String: Double] = [:]
        for id in queriedIds where !id.isBlank {
            out[id] = 0.0
        }
        for (id, rawList) in history where !id.isBlank {
            let sorted = rawList.sorted { ($0.double("lu") ?? 0.0) < ($1.double("lu") ?? 0.0) }
            let domain = id.split(separator: ".").first.map(String.init) ?? ""
            var lastValidState: String?
            var lastTargetTemp: Double?
            var lastFanMode: String?
            var lastCoverPos: Int?
            var lastLightBri: Int?
            var lastRealTs = 0.0

            for i in sorted.indices {
                let item = sorted[i]
                let state = item.str("s")?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                guard let lu = item.double("lu") else { continue }
                if invalidStates.contains(state) { continue }

                // Ignore brief teardown states emitted right (< 2s) before a device drops unavailable
                if i + 1 < sorted.count {
                    let next = sorted[i + 1]
                    let nextState = next.str("s")?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                    let nextLu = next.double("lu") ?? lu
                    let delta = nextLu - lu
                    if invalidStates.contains(nextState) && delta >= 0.0 && delta <= 2.0 {
                        continue
                    }
                }

                let attrs = item.obj("a")
                let targetTemp = attrs?.double("temperature")
                let fanMode = attrs?.str("fan_mode")
                let coverPos = attrs?.int("current_position")
                let lightBri = domain == "light" ? attrs?.int("brightness") : nil

                guard let prevValid = lastValidState else {
                    lastValidState = state
                    lastTargetTemp = targetTemp
                    lastFanMode = fanMode
                    lastCoverPos = coverPos
                    lastLightBri = lightBri
                    continue
                }

                var genuineChange = state != prevValid
                if !genuineChange && domain == "climate" {
                    if let t = targetTemp, let pt = lastTargetTemp, abs(t - pt) >= 0.1 {
                        genuineChange = true
                    } else if let fm = fanMode, let pfm = lastFanMode, fm != pfm {
                        genuineChange = true
                    }
                }
                if !genuineChange && domain == "cover" {
                    if let cp = coverPos, let pcp = lastCoverPos, abs(cp - pcp) >= 3 {
                        genuineChange = true
                    }
                }
                if !genuineChange && domain == "light" {
                    if let lb = lightBri, let plb = lastLightBri, abs(lb - plb) >= 8 {
                        genuineChange = true
                    }
                }

                if genuineChange && lu > lastRealTs {
                    lastRealTs = lu
                }
                lastValidState = state
                if let t = targetTemp { lastTargetTemp = t }
                if let fm = fanMode { lastFanMode = fm }
                if let cp = coverPos { lastCoverPos = cp }
                if let lb = lightBri { lastLightBri = lb }
            }
            out[id] = lastRealTs
        }
        return out
    }

    public static func effectiveLastUsedSec(
        entity: Entity?,
        localTouches: [String: Double],
        historyTimes: [String: Double] = [:]
    ) -> Double {
        guard let entity else { return 0.0 }
        let id = entity.id
        let localSec = localTouches[id].flatMap { ($0.isFinite && $0 > 0.0) ? $0 : nil } ?? 0.0
        let haSec: Double
        if let hist = historyTimes[id] {
            haSec = (hist.isFinite && hist > 0.0) ? hist : 0.0
        } else {
            haSec = (entity.lastChanged.isFinite && entity.lastChanged > 0.0) ? entity.lastChanged : 0.0
        }
        return max(haSec, localSec)
    }

    public static func effectiveGroupLastUsedSec(
        entityIds: [String],
        entities: [String: Entity],
        localTouches: [String: Double],
        activePowerIds: [String] = [],
        activeWattsThreshold: Double = 15.0,
        historyTimes: [String: Double] = [:]
    ) -> Double {
        var best = 0.0
        for id in entityIds where !id.isBlank {
            let e = entities[id]
            let localSec = localTouches[id].flatMap { ($0.isFinite && $0 > 0.0) ? $0 : nil } ?? 0.0
            let haSec: Double
            if let hist = historyTimes[id] {
                haSec = (hist.isFinite && hist > 0.0) ? hist : 0.0
            } else if let lc = e?.lastChanged, lc.isFinite, lc > 0.0 {
                haSec = lc
            } else {
                haSec = 0.0
            }
            best = max(best, max(haSec, localSec))
        }
        for id in activePowerIds where !id.isBlank {
            guard let e = entities[id] else { continue }
            let watts = Double(e.state) ?? 0.0
            if watts >= activeWattsThreshold, e.lastChanged.isFinite, e.lastChanged > 0.0 {
                best = max(best, e.lastChanged)
            }
        }
        return best
    }

    public static func sortByMode<T>(
        _ items: [T],
        mode: TabSortMode,
        nameOf: (T) -> String,
        lastUsedSecOf: (T) -> Double
    ) -> [T] {
        switch mode {
        case .recent:
            return items.sorted { lhs, rhs in
                let lt = lastUsedSecOf(lhs)
                let rt = lastUsedSecOf(rhs)
                if lt != rt { return lt > rt }
                return nameOf(lhs).lowercased() < nameOf(rhs).lowercased()
            }
        case .alpha:
            return items.sorted { nameOf($0).lowercased() < nameOf($1).lowercased() }
        }
    }
}

/// Tracks recent in-app touches & live entity transitions (filtering reconnect bursts).
public final class EntityRecencyStore: @unchecked Sendable {
    private static let storeKey = "house_console.entity_recency.json"
    private static let maxEntries = 200
    private static let invalidStates: Set<String> = ["", "unavailable", "unknown"]
    private static let trackedDomains: Set<String> = ["light", "climate", "cover", "vacuum", "switch", "input_boolean"]

    private let lock = NSLock()
    private let store: KeyValueStore
    private var rawMs: [String: Int64] = [:]
    private var lastValidState: [String: String] = [:]
    private var lastTargetTemp: [String: Double] = [:]
    private var lastCoverPos: [String: Int] = [:]
    private var lastLightBri: [String: Int] = [:]
    private var _historyTimes: [String: Double] = [:]

    public init(store: KeyValueStore = UserDefaultsKeyValueStore()) {
        self.store = store
        if let raw = store.string(forKey: Self.storeKey),
           let data = raw.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([String: Int64].self, from: data) {
            self.rawMs = decoded
        }
    }

    public var touches: [String: Double] {
        lock.withLock { rawMs.mapValues { Double($0) / 1000.0 } }
    }

    public var historyTimes: [String: Double] {
        lock.withLock { _historyTimes }
    }

    public func updateFromHistory(queriedIds: [String], history: [String: [JSONObject]]) {
        let extracted = TabSort.extractRealLastUsedFromHistory(queriedIds: queriedIds, history: history)
        lock.withLock {
            for (k, v) in extracted { _historyTimes[k] = v }
        }
    }

    @discardableResult
    public func observeEntities(_ entities: [String: Entity], nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Bool {
        guard !entities.isEmpty else { return false }
        return lock.withLock {
            var changed = false
            for (id, e) in entities {
                guard Self.trackedDomains.contains(e.domain) else { continue }
                let st = e.state.trimmingCharacters(in: .whitespacesAndNewlines)
                if Self.invalidStates.contains(st) { continue }
                let temp = e.domain == "climate" ? e.double("temperature") : nil
                let pos = e.domain == "cover" ? e.int("current_position") : nil
                let bri = e.domain == "light" ? e.int("brightness") : nil
                guard let prev = lastValidState[id] else {
                    lastValidState[id] = st
                    if let temp { lastTargetTemp[id] = temp }
                    if let pos { lastCoverPos[id] = pos }
                    if let bri { lastLightBri[id] = bri }
                    continue
                }
                let genuine = st != prev ||
                    (temp != nil && lastTargetTemp[id].map { abs(temp! - $0) >= 0.1 } == true) ||
                    (pos != nil && lastCoverPos[id].map { abs(pos! - $0) >= 3 } == true) ||
                    (bri != nil && lastLightBri[id].map { abs(bri! - $0) >= 8 } == true)
                lastValidState[id] = st
                if let temp { lastTargetTemp[id] = temp }
                if let pos { lastCoverPos[id] = pos }
                if let bri { lastLightBri[id] = bri }
                if genuine {
                    rawMs[id] = nowMs
                    changed = true
                }
            }
            if changed {
                pruneLocked()
                persistLocked()
            }
            return changed
        }
    }

    public func record(_ entityId: String, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) {
        guard !entityId.isBlank else { return }
        lock.withLock {
            rawMs[entityId] = nowMs
            pruneLocked()
            persistLocked()
        }
    }

    private func pruneLocked() {
        guard rawMs.count > Self.maxEntries else { return }
        let dropCount = rawMs.count - Self.maxEntries
        let oldest = rawMs.sorted { $0.value < $1.value }.prefix(dropCount).map(\.key)
        for key in oldest { rawMs.removeValue(forKey: key) }
    }

    private func persistLocked() {
        if let data = try? JSONEncoder().encode(rawMs),
           let str = String(data: data, encoding: .utf8) {
            store.set(str, forKey: Self.storeKey)
        }
    }
}
