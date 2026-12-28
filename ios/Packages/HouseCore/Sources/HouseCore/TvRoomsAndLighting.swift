import Foundation

/// Swift 6 parity for TV Room models/truth/bookmarks/voice
/// and Fixture Roles, WLED strict LAN safety, Night Min Glow, and Audio DSP.
public enum TvRoomsAndLighting {
    public static let maxWledDiscoveredDevices = 64

    public enum FixtureRole: String, CaseIterable, Sendable {
        case overhead = "overhead"
        case tvBias = "tv_bias"
        case stripAccent = "strip_accent"
        case pathway = "pathway"
        case task = "task"
    }

    public enum WledReachability: String, Sendable {
        case onlineOn
        case onlineOff
        case offlineUnreachable
    }

    public struct TvFavoriteBookmark: Codable, Equatable, Hashable, Sendable {
        public var id: String
        public var name: String
        public var kind: String
        public var target: String
        public var number: String
        public var aliases: [String]

        public init(id: String, name: String, kind: String = "channel", target: String = "", number: String = "", aliases: [String] = []) {
            self.id = id
            self.name = name
            self.kind = kind
            self.target = target
            self.number = number
            self.aliases = aliases
        }
    }

    public struct TvRoomSpec: Codable, Equatable, Hashable, Sendable {
        public var roomId: String
        public var areaId: String
        public var name: String
        public var streamerType: String
        public var tvEntity: String
        public var streamerMedia: String
        public var streamerRemote: String
        public var audioEntity: String
        public var powerMode: String
        public var unavailableIsOff: Bool
        public var tvWakeViaStreamerCec: Bool
        public var volumeLimitPct: Int
        public var favoritesMode: String
        public var customFavorites: [TvFavoriteBookmark]

        public init(
            roomId: String,
            areaId: String = "",
            name: String = "",
            streamerType: String = "generic",
            tvEntity: String = "",
            streamerMedia: String = "",
            streamerRemote: String = "",
            audioEntity: String = "",
            powerMode: String = "hybrid",
            unavailableIsOff: Bool = false,
            tvWakeViaStreamerCec: Bool = false,
            volumeLimitPct: Int = 75,
            favoritesMode: String = "inherit",
            customFavorites: [TvFavoriteBookmark] = []
        ) {
            self.roomId = roomId
            self.areaId = areaId
            self.name = name
            self.streamerType = streamerType
            self.tvEntity = tvEntity
            self.streamerMedia = streamerMedia
            self.streamerRemote = streamerRemote
            self.audioEntity = audioEntity
            self.powerMode = powerMode
            self.unavailableIsOff = unavailableIsOff
            self.tvWakeViaStreamerCec = tvWakeViaStreamerCec
            self.volumeLimitPct = volumeLimitPct
            self.favoritesMode = favoritesMode
            self.customFavorites = customFavorites
        }
    }

    public struct TvPowerTruth: Equatable, Sendable {
        public let isOn: Bool?
        public let quality: String
        public let streamerAwakeWhileTvOff: Bool
        public let statusLabel: String
    }

    public struct TvVoiceResolution: Equatable, Sendable {
        public let ok: Bool
        public let roomId: String
        public let action: String
        public let param: String
        public let speech: String
    }

    private static let onStates: Set<String> = ["on", "playing", "paused", "idle", "buffering"]
    private static let offStates: Set<String> = ["off", "standby"]

    public static func observedPower(_ state: String?, unavailableIsOff: Bool = false) -> Bool? {
        let st = (state ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if onStates.contains(st) { return true }
        if offStates.contains(st) { return false }
        if st == "unavailable" && unavailableIsOff { return false }
        return nil
    }

    public static func resolveTvPowerTruth(
        room: TvRoomSpec,
        screenState: String?,
        streamerState: String?,
        inferredOn: Bool? = nil
    ) -> TvPowerTruth {
        let screenId = !room.tvEntity.isEmpty ? room.tvEntity : (room.streamerType == "integrated_android_tv" ? room.streamerMedia : "")
        let obs = !screenId.isEmpty ? observedPower(screenState, unavailableIsOff: room.unavailableIsOff) : nil
        let resolved: Bool?
        let quality: String
        switch room.powerMode {
        case "observed":
            resolved = obs
            quality = obs != nil ? "observed" : "unknown"
        case "inferred":
            resolved = inferredOn
            quality = inferredOn != nil ? "inferred" : "unknown"
        default:
            resolved = obs ?? inferredOn
            quality = obs != nil ? "observed" : (inferredOn != nil ? "inferred" : "unknown")
        }
        let streamerAwake = onStates.contains((streamerState ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased())
        let awakeWhileOff = (resolved == false) && !room.tvEntity.isEmpty && !room.streamerMedia.isEmpty && room.tvEntity != room.streamerMedia && streamerAwake
        let label = awakeWhileOff ? "TV off · Streamer awake" : (resolved == true ? "Live" : (resolved == false ? "Off" : "Status unknown"))
        return TvPowerTruth(isOn: resolved, quality: quality, streamerAwakeWhileTvOff: awakeWhileOff, statusLabel: label)
    }

    public static func effectiveFavorites(room: TvRoomSpec, household: [TvFavoriteBookmark]) -> [TvFavoriteBookmark] {
        switch room.favoritesMode {
        case "custom": return Array(room.customFavorites.prefix(100))
        case "extend":
            var order: [String] = []
            var byId: [String: TvFavoriteBookmark] = [:]
            for b in household {
                if byId[b.id] == nil { order.append(b.id) }
                byId[b.id] = b
            }
            for b in room.customFavorites {
                if byId[b.id] == nil { order.append(b.id) }
                byId[b.id] = b
            }
            return Array(order.compactMap { byId[$0] }.prefix(100))
        default:
            return Array(household.prefix(100))
        }
    }

    public static func resolveTvVoiceCommand(
        utterance: String,
        rooms: [TvRoomSpec],
        detectedAreaId: String? = nil,
        occupiedAreaIds: Set<String> = []
    ) -> TvVoiceResolution? {
        let low = utterance.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !low.isEmpty, !rooms.isEmpty else { return nil }
        let triggers = ["tv", "television", "pause", "resume", "guide", "mute", "sleep timer"]
        guard triggers.contains(where: { low.contains($0) }) else { return nil }
        let picked: TvRoomSpec
        if let named = rooms.first(where: { !$0.name.isEmpty && low.contains($0.name.lowercased()) }) {
            picked = named
        } else if let aid = detectedAreaId, !aid.isEmpty, rooms.filter({ $0.areaId == aid }).count == 1 {
            picked = rooms.first { $0.areaId == aid }!
        } else {
            let occ = rooms.filter { occupiedAreaIds.contains($0.areaId) }
            if occ.count == 1 { picked = occ[0] }
            else if rooms.count == 1 { picked = rooms[0] }
            else { return TvVoiceResolution(ok: false, roomId: "", action: "", param: "", speech: "Say the room name.") }
        }
        if let sleepMatch = low.range(of: #"in\s+(\d+)\s*(?:min|minute|minutes)"#, options: .regularExpression) {
            let digits = low[sleepMatch].filter(\.isNumber)
            if let mins = Int(digits), mins > 0 {
                return TvVoiceResolution(ok: true, roomId: picked.roomId, action: "sleep_timer", param: String(min(mins, 240)), speech: "Setting \(picked.name) sleep timer for \(min(mins, 240)) minutes.")
            }
        }
        if low.contains("cancel sleep timer") || low.contains("clear sleep timer") {
            return TvVoiceResolution(ok: true, roomId: picked.roomId, action: "clear_sleep_timer", param: "", speech: "Cleared \(picked.name) sleep timer.")
        }
        if low.contains("turn off") || low.contains("tv off") {
            return TvVoiceResolution(ok: true, roomId: picked.roomId, action: "power_off", param: "", speech: "Turning off \(picked.name).")
        }
        if low.contains("turn on") || low.contains("tv on") {
            return TvVoiceResolution(ok: true, roomId: picked.roomId, action: "power_on", param: "", speech: "Turning on \(picked.name).")
        }
        if low.contains("pause") {
            return TvVoiceResolution(ok: true, roomId: picked.roomId, action: "key", param: "pause", speech: "Paused \(picked.name).")
        }
        if low.contains("resume") || low.contains("play") {
            return TvVoiceResolution(ok: true, roomId: picked.roomId, action: "key", param: "play", speech: "Resumed \(picked.name).")
        }
        if low.contains("unmute") {
            return TvVoiceResolution(ok: true, roomId: picked.roomId, action: "mute", param: "false", speech: "Unmuted \(picked.name).")
        }
        if low.contains("mute") {
            return TvVoiceResolution(ok: true, roomId: picked.roomId, action: "mute", param: "true", speech: "Muted \(picked.name).")
        }
        if low.contains("guide") {
            return TvVoiceResolution(ok: true, roomId: picked.roomId, action: "key", param: "guide", speech: "Opening Guide on \(picked.name).")
        }
        return nil
    }

    public static func isStrictPrivateIPv4(_ raw: String) -> Bool {
        let clean = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, clean.count <= 15 else { return false }
        let parts = clean.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return false }
        var octets: [Int] = []
        for p in parts {
            guard !p.isEmpty, p.count <= 3,
                  !(p.count > 1 && p.hasPrefix("0")),
                  p.allSatisfy({ $0.isASCII && $0.isNumber }),
                  let v = Int(p), (0...255).contains(v) else { return false }
            octets.append(v)
        }
        return octets[0] == 10 || (octets[0] == 172 && (16...31).contains(octets[1])) || (octets[0] == 192 && octets[1] == 168)
    }

    public static func resolveWledReachability(powerOn: Bool?, reachable: Bool) -> WledReachability {
        guard reachable else { return .offlineUnreachable }
        return powerOn == true ? .onlineOn : .onlineOff
    }

    public static func isGentleWledEffect(_ effectName: String) -> Bool {
        let low = effectName.lowercased()
        return !["strobe", "police", "siren", "lightning", "blink", "flash"].contains { low.contains($0) }
    }

    public static func inferFixtureRole(entityId: String, name: String, explicitRoles: [String: String] = [:]) -> FixtureRole {
        if let raw = explicitRoles[entityId], let role = FixtureRole(rawValue: raw) { return role }
        let blob = "\(entityId) \(name)".lowercased()
        if blob.contains("tv") || blob.contains("bias") || blob.contains("backlight") || blob.contains("monitor") { return .tvBias }
        if blob.contains("strip") || blob.contains("wled") || blob.contains("shelf") || blob.contains("cabinet") || blob.contains("accent") { return .stripAccent }
        if blob.contains("hall") || blob.contains("stair") || blob.contains("entry") || blob.contains("night") || blob.contains("path") { return .pathway }
        if blob.contains("lamp") || blob.contains("desk") || blob.contains("bedside") || blob.contains("sconce") { return .task }
        return .overhead
    }

    public static func computeNightMinStep(currentPct: Int, deltaPct: Int, minFloorPct: Int = 3) -> Int {
        let floor = min(max(minFloorPct, 1), 20)
        let raw = currentPct + deltaPct
        if deltaPct < 0 && currentPct > floor && raw < floor {
            return floor
        }
        return min(max(raw, 0), 100)
    }

    public static func lowLumaConfidenceGlow(r: Int, g: Int, b: Int, neutral: (Int, Int, Int) = (240, 198, 148)) -> (Int, Int, Int) {
        let maxC = Double(max(r, max(g, b)))
        let t = min(max((maxC - 2.0) / 10.0, 0.0), 1.0)
        let conf = t * t * (3.0 - 2.0 * t)
        return (
            min(max(Int((Double(neutral.0) + Double(r - neutral.0) * conf).rounded()), 0), 255),
            min(max(Int((Double(neutral.1) + Double(g - neutral.1) * conf).rounded()), 0), 255),
            min(max(Int((Double(neutral.2) + Double(b - neutral.2) * conf).rounded()), 0), 255)
        )
    }

    public struct ApplePlaybackGuard: Sendable {
        private let monitorSeconds: Double
        private let resumeLimit: Int
        private let resumeCooldown: Double
        private var firstPlayAt: Double?
        private var monitorUntil: Double?
        private var lastResumeAt: Double?
        public private(set) var resumeCount: Int = 0
        private var playingSamples = 0
        private var pausedSamples = 0

        public init(monitorSeconds: Double = 0.0, resumeLimit: Int = 2, resumeCooldown: Double = 6.0) {
            self.monitorSeconds = monitorSeconds
            self.resumeLimit = resumeLimit
            self.resumeCooldown = resumeCooldown
        }

        public mutating func observe(state: String, nowSec: Double, appActive: Bool) -> String {
            guard appActive else { playingSamples = 0; pausedSamples = 0; return "wait" }
            if state == "playing" {
                playingSamples += 1; pausedSamples = 0
                if playingSamples >= 2 {
                    if firstPlayAt == nil { firstPlayAt = nowSec; monitorUntil = nowSec + max(0.0, monitorSeconds) }
                    if let mu = monitorUntil, nowSec >= mu { return "success" }
                }
                return "wait"
            }
            playingSamples = 0
            guard state == "paused" else { pausedSamples = 0; return "wait" }
            pausedSamples += 1
            guard pausedSamples >= 2, resumeCount < resumeLimit else { return "wait" }
            if let lr = lastResumeAt, (nowSec - lr) < resumeCooldown { return "wait" }
            resumeCount += 1; lastResumeAt = nowSec; pausedSamples = 0
            monitorUntil = max(monitorUntil ?? 0.0, nowSec + 6.0)
            return "resume"
        }
    }
}
