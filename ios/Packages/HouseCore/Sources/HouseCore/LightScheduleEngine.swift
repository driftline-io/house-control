import Foundation
#if canImport(CryptoKit)
import CryptoKit
#endif

/// Cross-platform lighting schedule, perceptual smooth-fade, brightness rescue, weekly-ring conflict,
/// capability-routing, and deterministic vacation-jitter engine mirroring Kotlin `:core-ha` (`#1–#7`).
public enum ScheduleTimeKind: String, Codable, Equatable, Sendable {
    case fixed = "FIXED"
    case sunrise = "SUNRISE"
    case sunset = "SUNSET"
}

public struct ScheduleTimeSpec: Codable, Equatable, Sendable {
    public var kind: ScheduleTimeKind
    public var hour: Int
    public var minute: Int
    public var sunOffsetMin: Int
    public var notBeforeMinutes: Int?
    public var notAfterMinutes: Int?

    public init(
        kind: ScheduleTimeKind = .fixed,
        hour: Int = 19,
        minute: Int = 0,
        sunOffsetMin: Int = 0,
        notBeforeMinutes: Int? = nil,
        notAfterMinutes: Int? = nil
    ) {
        self.kind = kind
        self.hour = hour
        self.minute = minute
        self.sunOffsetMin = sunOffsetMin
        self.notBeforeMinutes = notBeforeMinutes
        self.notAfterMinutes = notAfterMinutes
    }
}

public struct ScheduleTransitionSpec: Codable, Equatable, Sendable {
    public var smooth: Bool
    public var durationSec: Int
    public var gammaOn: Double
    public var gammaOff: Double

    public init(smooth: Bool = false, durationSec: Int = 300, gammaOn: Double = 1.8, gammaOff: Double = 1.6) {
        self.smooth = smooth
        self.durationSec = durationSec
        self.gammaOn = gammaOn
        self.gammaOff = gammaOff
    }
}

public struct LightScheduleRule: Codable, Equatable, Sendable {
    public static let skipNone = "none"
    public static let skipCycle = "cycle"
    public static let skipOffOnly = "off_only"

    public var id: String
    public var name: String
    public var enabled: Bool
    public var days: [Int]
    public var start: ScheduleTimeSpec
    public var autoOff: ScheduleTimeSpec?
    public var floorIds: [String]
    public var areaIds: [String]
    public var entityIds: [String]
    public var excludeEntityIds: [String]
    public var brightnessPct: Int
    public var colorTempKelvin: Int?
    public var transition: ScheduleTransitionSpec
    public var rescueEnabled: Bool
    public var skipMode: String
    public var overrideNextEpochMin: Int64?
    public var shadowMode: Bool

    public init(
        id: String,
        name: String,
        enabled: Bool = true,
        days: [Int] = [0, 1, 2, 3, 4, 5, 6],
        start: ScheduleTimeSpec = ScheduleTimeSpec(),
        autoOff: ScheduleTimeSpec? = nil,
        floorIds: [String] = [],
        areaIds: [String] = [],
        entityIds: [String] = [],
        excludeEntityIds: [String] = [],
        brightnessPct: Int = 80,
        colorTempKelvin: Int? = nil,
        transition: ScheduleTransitionSpec = ScheduleTransitionSpec(),
        rescueEnabled: Bool = true,
        skipMode: String = skipNone,
        overrideNextEpochMin: Int64? = nil,
        shadowMode: Bool = false
    ) {
        self.id = id
        self.name = name
        self.enabled = enabled
        self.days = days
        self.start = start
        self.autoOff = autoOff
        self.floorIds = floorIds
        self.areaIds = areaIds
        self.entityIds = entityIds
        self.excludeEntityIds = excludeEntityIds
        self.brightnessPct = brightnessPct
        self.colorTempKelvin = colorTempKelvin
        self.transition = transition
        self.rescueEnabled = rescueEnabled
        self.skipMode = skipMode
        self.overrideNextEpochMin = overrideNextEpochMin
        self.shadowMode = shadowMode
    }
}

public struct LightRescueSnapshot: Codable, Equatable, Sendable {
    public var entityId: String
    public var brightnessPct: Int
    public var colorMode: String
    public var colorTempKelvin: Int?
    public var offAtMs: Int64
    public var expiredOrCancelled: Bool

    public init(entityId: String, brightnessPct: Int, colorMode: String = "", colorTempKelvin: Int? = nil, offAtMs: Int64 = 0, expiredOrCancelled: Bool = false) {
        self.entityId = entityId
        self.brightnessPct = brightnessPct
        self.colorMode = colorMode
        self.colorTempKelvin = colorTempKelvin
        self.offAtMs = offAtMs
        self.expiredOrCancelled = expiredOrCancelled
    }
}

public struct LightCapabilityCandidate: Equatable, Sendable {
    public var entityId: String
    public var areaId: String?
    public var isGroupWrapper: Bool
    public var isSwitchAsLight: Bool
    public var supportedFeatures: Int
    public var minColorTempKelvin: Int?
    public var maxColorTempKelvin: Int?

    public init(entityId: String, areaId: String? = nil, isGroupWrapper: Bool = false, isSwitchAsLight: Bool = false, supportedFeatures: Int = 0, minColorTempKelvin: Int? = nil, maxColorTempKelvin: Int? = nil) {
        self.entityId = entityId
        self.areaId = areaId
        self.isGroupWrapper = isGroupWrapper
        self.isSwitchAsLight = isSwitchAsLight
        self.supportedFeatures = supportedFeatures
        self.minColorTempKelvin = minColorTempKelvin
        self.maxColorTempKelvin = maxColorTempKelvin
    }
}

public struct LightingConflict: Equatable, Sendable {
    public var ruleAId: String
    public var ruleBId: String
    public var sharedEntityCount: Int
    public var overlapMinutes: Int
}

public struct FadeStep: Equatable, Sendable {
    public var stepIndex: Int
    public var offsetSec: Int
    public var targetBrightnessPct: Int
    public var omitTransitionOnFinalOff: Bool
}

public enum LightScheduleEngine {
    public static let featureTransitionBit = 32
    public static let minutesPerDay = 1440
    public static let minutesPerWeek = 10080
    public static let minOffDwellMs: Int64 = 5_000
    public static let overrideBriTolerancePct = 15
    public static let overrideKelvinTolerance = 250

    private static let explicitLightKeys: Set<String> = [
        "brightness", "brightness_pct", "brightness_step", "brightness_step_pct",
        "color_temp", "color_temp_kelvin", "kelvin", "rgb_color", "rgbw_color",
        "rgbww_color", "hs_color", "xy_color", "white", "effect", "profile",
    ]

    public static func resolveMinuteOfDay(_ spec: ScheduleTimeSpec, sunriseMin: Int = 390, sunsetMin: Int = 1140) -> Int {
        let clampedOff = max(-180, min(180, spec.sunOffsetMin))
        var raw: Int
        switch spec.kind {
        case .fixed: raw = max(0, min(23, spec.hour)) * 60 + max(0, min(59, spec.minute))
        case .sunrise: raw = sunriseMin + clampedOff
        case .sunset: raw = sunsetMin + clampedOff
        }
        raw = max(0, min(minutesPerDay - 1, raw))
        if let lo = spec.notBeforeMinutes, let hi = spec.notAfterMinutes, lo <= hi {
            return max(lo, min(hi, raw))
        }
        if let lo = spec.notBeforeMinutes, raw < lo { raw = lo }
        if let hi = spec.notAfterMinutes, raw > hi { raw = hi }
        return max(0, min(minutesPerDay - 1, raw))
    }

    public static func resolveDailyWindow(_ rule: LightScheduleRule, sunriseMin: Int = 390, sunsetMin: Int = 1140) -> (startMin: Int, offMin: Int?, spansOvernight: Bool) {
        let s = resolveMinuteOfDay(rule.start, sunriseMin: sunriseMin, sunsetMin: sunsetMin)
        guard let offSpec = rule.autoOff else { return (s, nil, false) }
        let o = resolveMinuteOfDay(offSpec, sunriseMin: sunriseMin, sunsetMin: sunsetMin)
        return (s, o, o <= s)
    }

    public static func recommendedSkipMode(nowMin: Int, startMin: Int, offMin: Int?, spansOvernight: Bool, scheduledTodayOrYesterday: Bool) -> String {
        guard let o = offMin, scheduledTodayOrYesterday else { return LightScheduleRule.skipCycle }
        let m = ((nowMin % minutesPerDay) + minutesPerDay) % minutesPerDay
        let inCycle = spansOvernight ? (m >= startMin || m < o) : (m >= startMin && m < o)
        return inCycle ? LightScheduleRule.skipOffOnly : LightScheduleRule.skipCycle
    }

    public static func resolveTargetEntities(_ rule: LightScheduleRule, candidates: [LightCapabilityCandidate], floorByArea: [String: String]) -> [LightCapabilityCandidate] {
        let floors = Set(rule.floorIds.map { $0.trimmingCharacters(in: .whitespaces).lowercased() }.filter { !$0.isEmpty })
        let areas = Set(rule.areaIds.map { $0.trimmingCharacters(in: .whitespaces).lowercased() }.filter { !$0.isEmpty })
        let explicit = Set(rule.entityIds.map { $0.trimmingCharacters(in: .whitespaces).lowercased() }.filter { !$0.isEmpty })
        let excluded = Set(rule.excludeEntityIds.map { $0.trimmingCharacters(in: .whitespaces).lowercased() }.filter { !$0.isEmpty })
        return candidates.filter { c in
            let eid = c.entityId.trimmingCharacters(in: .whitespaces).lowercased()
            if excluded.contains(eid) || c.isGroupWrapper || c.isSwitchAsLight { return false }
            let area = c.areaId?.trimmingCharacters(in: .whitespaces).lowercased()
            let floor = area.flatMap { floorByArea[$0] ?? floorByArea[c.areaId ?? ""] }?.trimmingCharacters(in: .whitespaces).lowercased()
            return explicit.contains(eid) || (area != nil && areas.contains(area!)) || (floor != nil && floors.contains(floor!))
        }.sorted { $0.entityId < $1.entityId }
    }

    public static func clampColorTempForBulb(_ kelvin: Int, candidate: LightCapabilityCandidate) -> Int {
        let lo = max(1500, min(6500, candidate.minColorTempKelvin ?? 2000))
        let hi = max(lo, min(9000, candidate.maxColorTempKelvin ?? 6500))
        return max(lo, min(hi, kelvin))
    }

    public static func supportsTransition(_ supportedFeatures: Int) -> Bool {
        (supportedFeatures & featureTransitionBit) != 0
    }

    public static func detectConflicts(rules: [LightScheduleRule], candidates: [LightCapabilityCandidate], floorByArea: [String: String], sunriseMin: Int = 390, sunsetMin: Int = 1140) -> [LightingConflict] {
        let active = rules.filter(\.enabled)
        func segs(_ r: LightScheduleRule) -> [(Int, Int)] {
            let win = resolveDailyWindow(r, sunriseMin: sunriseMin, sunsetMin: sunsetMin)
            let dur = win.offMin.map { $0 > win.startMin ? max(1, $0 - win.startMin) : max(1, (minutesPerDay - win.startMin) + $0) } ?? 15
            let ds = r.days.isEmpty ? [0, 1, 2, 3, 4, 5, 6] : Array(Set(r.days.map { (($0 % 7) + 7) % 7 })).sorted()
            var res: [(Int, Int)] = []
            for d in ds {
                let s = d * minutesPerDay + win.startMin
                let e = s + dur
                if e <= minutesPerWeek { res.append((s, e)) } else { res.append((s, minutesPerWeek)); res.append((0, e - minutesPerWeek)) }
            }
            return res
        }
        var out: [LightingConflict] = []
        let tSets = active.map { Set(resolveTargetEntities($0, candidates: candidates, floorByArea: floorByArea).map(\.entityId)) }
        let segList = active.map(segs)
        for i in 0..<active.count where !tSets[i].isEmpty {
            for j in (i + 1)..<active.count {
                let shared = tSets[i].intersection(tSets[j])
                if shared.isEmpty { continue }
                var ov = 0
                for (sa, ea) in segList[i] {
                    for (sb, eb) in segList[j] {
                        ov += max(0, min(ea, eb) - max(sa, sb))
                    }
                }
                if ov > 0 {
                    out.append(LightingConflict(ruleAId: active[i].id, ruleBId: active[j].id, sharedEntityCount: shared.count, overlapMinutes: ov))
                }
            }
        }
        return out
    }

    public static func perceptualBrightnessPct(startPct: Int, targetPct: Int, fraction: Double, gammaOn: Double = 1.8, gammaOff: Double = 1.6) -> Int {
        let t = max(0.0, min(1.0, fraction))
        let curved = targetPct >= startPct ? pow(t, max(1.0, min(3.0, gammaOn))) : 1.0 - pow(1.0 - t, max(1.0, min(3.0, gammaOff)))
        return max(0, min(100, Int((Double(startPct) + Double(targetPct - startPct) * curved).rounded())))
    }

    public static func buildFadeSteps(startPct: Int, targetPct: Int, durationSec: Int) -> [FadeStep] {
        let dur = max(15, min(3600, durationSec))
        let count = dur <= 30 ? 6 : (dur <= 120 ? 12 : (dur <= 600 ? 20 : 30))
        return (1...count).map { idx in
            FadeStep(
                stepIndex: idx,
                offsetSec: Int((Double(dur * idx) / Double(count)).rounded()),
                targetBrightnessPct: perceptualBrightnessPct(startPct: startPct, targetPct: targetPct, fraction: Double(idx) / Double(count)),
                omitTransitionOnFinalOff: idx == count && targetPct == 0
            )
        }
    }

    public static func shouldApplyRescue(_ snap: LightRescueSnapshot, turnedOnAtMs: Int64, minDwellMs: Int64 = minOffDwellMs) -> Bool {
        if snap.expiredOrCancelled || !(1...100).contains(snap.brightnessPct) { return false }
        if snap.offAtMs > 0 && (turnedOnAtMs - snap.offAtMs) < minDwellMs { return false }
        return true
    }

    public static func shouldCancelRescueForServiceCall(_ keys: Set<String>) -> Bool {
        keys.contains { explicitLightKeys.contains($0.lowercased()) }
    }

    public static func applyPairedVacationJitter(startMin: Int, endMin: Int, maxJitterMin: Int, seedKey: String, dateIso: String) -> (Int, Int) {
        let cap = max(0, min(60, maxJitterMin))
        if cap == 0 || endMin <= startMin + 5 { return (startMin, endMin) }
        func jitter(_ leg: String) -> Int {
            let bytes = sha256Bytes(Data("\(seedKey):\(leg)|\(dateIso)".utf8))
            let raw = (Int(bytes[0]) << 8) | Int(bytes[1])
            return (raw % (cap * 2 + 1)) - cap
        }
        let s = max(0, min(minutesPerDay - 15, startMin + jitter("on")))
        let e = max(s + 10, min(minutesPerDay - 1, endMin + jitter("off")))
        return (s, e)
    }

    private static func sha256Bytes(_ input: Data) -> [UInt8] {
        #if canImport(CryptoKit)
        return Array(SHA256.hash(data: input))
        #else
        var msg = [UInt8](input)
        let bitLen = UInt64(msg.count) * 8
        msg.append(0x80)
        while (msg.count % 64) != 56 { msg.append(0) }
        for s in stride(from: 56, through: 0, by: -8) { msg.append(UInt8((bitLen >> s) & 0xff)) }
        let k: [UInt32] = [
            0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
            0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
            0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
            0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
            0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
            0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
            0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
            0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2,
        ]
        var h: [UInt32] = [0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19]
        @inline(__always) func r(_ x: UInt32, _ n: UInt32) -> UInt32 { (x >> n) | (x << (32 - n)) }
        for off in stride(from: 0, to: msg.count, by: 64) {
            var w = [UInt32](repeating: 0, count: 64)
            for i in 0..<16 { w[i] = (UInt32(msg[off + i*4])<<24)|(UInt32(msg[off + i*4 + 1])<<16)|(UInt32(msg[off + i*4 + 2])<<8)|UInt32(msg[off + i*4 + 3]) }
            for i in 16..<64 { let s0 = r(w[i-15],7)^r(w[i-15],18)^(w[i-15]>>3); let s1 = r(w[i-2],17)^r(w[i-2],19)^(w[i-2]>>10); w[i] = w[i-16] &+ s0 &+ w[i-7] &+ s1 }
            var (a,b,c,d,e,f,g,hh) = (h[0],h[1],h[2],h[3],h[4],h[5],h[6],h[7])
            for i in 0..<64 {
                let S1 = r(e,6)^r(e,11)^r(e,25); let ch = (e & f) ^ ((~e) & g); let t1 = hh &+ S1 &+ ch &+ k[i] &+ w[i]
                let S0 = r(a,2)^r(a,13)^r(a,22); let maj = (a & b) ^ (a & c) ^ (b & c); let t2 = S0 &+ maj
                hh=g; g=f; f=e; e=d &+ t1; d=c; c=b; b=a; a=t1 &+ t2
            }
            for (idx, v) in [a,b,c,d,e,f,g,hh].enumerated() { h[idx] = h[idx] &+ v }
        }
        return h.flatMap { [UInt8(($0>>24)&0xff), UInt8(($0>>16)&0xff), UInt8(($0>>8)&0xff), UInt8($0&0xff)] }
        #endif
    }
}
