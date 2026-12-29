import Foundation
#if canImport(CryptoKit)
import CryptoKit
#endif

// MARK: - Bill-Zero Energy MPC & Local Tariff Parser

public enum EnergyMpcEngine {
    public struct ParsedBillTariff: Equatable, Sendable {
        public var peakRate: Double?
        public var offPeakRate: Double?
        public var exportRate: Double?
        public var dailySupply: Double?
        public var matchedFields: Int
    }

    private static func matchRate(in text: String, pattern: String) -> Double? {
        guard let re = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]) else { return nil }
        let range = NSRange(text.startIndex..., in: text)
        guard let match = re.firstMatch(in: text, options: [], range: range),
              match.numberOfRanges >= 2,
              let gRange = Range(match.range(at: 1), in: text),
              let val = Double(text[gRange]), val.isFinite, val >= 0.0, val <= 5.0 else {
            return nil
        }
        return val
    }

    public static func parseBillTextToTariff(_ rawText: String) -> ParsedBillTariff {
        let peak = matchRate(in: rawText, pattern: #"peak[^\d$]{0,20}\$?\s*([0-9]+\.[0-9]{2,4})"#)
        let offPeak = matchRate(in: rawText, pattern: #"off[\s-]?peak[^\d$]{0,20}\$?\s*([0-9]+\.[0-9]{2,4})"#)
        let export = matchRate(in: rawText, pattern: #"(?:feed[\s-]?in|export|solar\s*credit)[^\d$]{0,20}\$?\s*([0-9]+\.[0-9]{2,4})"#)
        let supply = matchRate(in: rawText, pattern: #"(?:supply|daily\s*charge|standing)[^\d$]{0,20}\$?\s*([0-9]+\.[0-9]{2,4})"#)
        let count = [peak, offPeak, export, supply].compactMap { $0 }.count
        return ParsedBillTariff(peakRate: peak, offPeakRate: offPeak, exportRate: export, dailySupply: supply, matchedFields: count)
    }
}

// MARK: - Care Circle & GF(256) Shamir 2-of-3 Heirloom Recovery

public enum CareCircleEngine {
    public enum LanternStatus: String, Equatable, Sendable {
        case waiting, settled, gentleNudge, escalated
    }

    public static func evaluateMorningLantern(
        firstActivityMs: Int64?,
        expectedByMs: Int64,
        nowMs: Int64,
        siblingAcksCount: Int = 0
    ) -> LanternStatus {
        if let first = firstActivityMs, first > 0 { return .settled }
        if nowMs <= expectedByMs { return .waiting }
        if siblingAcksCount > 0 { return .settled }
        if nowMs - expectedByMs >= 60 * 60_000 { return .escalated }
        return .gentleNudge
    }

    public static func evaluateBreakGlass(approverIds: Set<String>, requiredCount: Int = 2) -> Bool {
        let distinct = Set(approverIds.map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }.filter { !$0.isEmpty })
        return distinct.count >= max(requiredCount, 2)
    }
}

public enum ShamirHeirloom2Of3 {
    private static let prefix = "hc-heirloom"
    private static let poly: Int = 0x11B

    private static func gfMul(_ aIn: Int, _ bIn: Int) -> Int {
        var a = aIn & 0xFF
        var b = bIn & 0xFF
        var res = 0
        while b != 0 {
            if (b & 1) != 0 { res ^= a }
            a <<= 1
            if (a & 0x100) != 0 { a ^= poly }
            b >>= 1
        }
        return res & 0xFF
    }

    private static func gfPow(_ aIn: Int, _ expIn: Int) -> Int {
        var base = aIn & 0xFF
        var exp = expIn
        var res = 1
        while exp > 0 {
            if (exp & 1) != 0 { res = gfMul(res, base) }
            base = gfMul(base, base)
            exp >>= 1
        }
        return res
    }

    private static func gfInv(_ a: Int) -> Int { gfPow(a, 254) }

    private static func toHex(_ bytes: [UInt8]) -> String {
        bytes.map { String(format: "%02x", $0) }.joined()
    }

    private static func fromHex(_ hex: String) -> [UInt8]? {
        guard !hex.isEmpty, hex.count % 2 == 0 else { return nil }
        var out: [UInt8] = []
        out.reserveCapacity(hex.count / 2)
        var idx = hex.startIndex
        while idx < hex.endIndex {
            let next = hex.index(idx, offsetBy: 2)
            guard let byte = UInt8(hex[idx..<next], radix: 16) else { return nil }
            out.append(byte)
            idx = next
        }
        return out
    }

    public static func split2Of3(secretUtf8: String) -> [String] {
        let bytes = Array(secretUtf8.utf8)
        precondition(!bytes.isEmpty, "Secret cannot be empty")
        var rng = SystemRandomNumberGenerator()
        let slopes: [UInt8] = (0..<bytes.count).map { _ in UInt8.random(in: 0...255, using: &rng) }
        return (1...3).map { x in
            let y: [UInt8] = (0..<bytes.count).map { i in
                UInt8(Int(bytes[i]) ^ gfMul(Int(slopes[i]), x))
            }
            return "\(prefix):\(x):\(toHex(y))"
        }
    }

    public static func reconstructFromAny2(_ shareA: String, _ shareB: String) -> String? {
        let pa = shareA.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: ":").map(String.init)
        let pb = shareB.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: ":").map(String.init)
        guard pa.count == 3, pb.count == 3, pa[0] == prefix, pb[0] == prefix,
              let x1 = Int(pa[1]), let x2 = Int(pb[1]),
              (1...3).contains(x1), (1...3).contains(x2), x1 != x2,
              let y1 = fromHex(pa[2]), let y2 = fromHex(pb[2]),
              y1.count == y2.count else {
            return nil
        }
        let denom = gfInv(x1 ^ x2)
        let l1 = gfMul(x2, denom)
        let l2 = gfMul(x1, denom)
        let secret: [UInt8] = (0..<y1.count).map { i in
            UInt8(gfMul(l1, Int(y1[i])) ^ gfMul(l2, Int(y2[i])))
        }
        return String(bytes: secret, encoding: .utf8)
    }
}

// MARK: - Peacekeeper Engine

public enum PeacekeeperEngine {
    public struct MemberComfortPref: Equatable, Sendable {
        public var memberName: String
        public var preferredC: Double
        public init(memberName: String, preferredC: Double) {
            self.memberName = memberName; self.preferredC = preferredC
        }
    }

    public struct RoomTreaty: Equatable, Sendable {
        public var targetC: Double
        public var bandLowC: Double
        public var bandHighC: Double
        public var summary: String
    }

    public static func computeRoomTreaty(_ prefs: [MemberComfortPref], minC: Double = 17.0, maxC: Double = 26.0) -> RoomTreaty? {
        let valid = prefs.filter { $0.preferredC.isFinite }
        guard !valid.isEmpty else { return nil }
        let avg = valid.map { min(max($0.preferredC, minC), maxC) }.reduce(0, +) / Double(valid.count)
        let target = (avg * 2.0).rounded() / 2.0
        let lo = max(minC, target - 1.0)
        let hi = min(maxC, target + 1.0)
        let names = valid.map { $0.memberName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Member" : $0.memberName.trimmingCharacters(in: .whitespacesAndNewlines) }.joined(separator: " & ")
        return RoomTreaty(targetC: target, bandLowC: lo, bandHighC: hi, summary: "Shared target \(String(format: "%.1f", target))°C for \(names)")
    }
}

// MARK: - Privacy Shield & Glasshouse Merkle Safety Passport

public enum PrivacyShieldEngine {
    public enum CameraCutoffState: String, Equatable, Sendable {
        case verifiedZeroWatt, poweredOn, unverified
    }

    public struct SafetyClaim: Equatable, Sendable {
        public var key: String
        public var value: String
        public init(key: String, value: String) { self.key = key; self.value = value }
    }

    public struct MerklePassport: Equatable, Sendable {
        public var merkleRootHex: String
        public var leafHashes: [String]
        public var claims: [SafetyClaim]
        public var generatedAtMs: Int64
    }

    public static func verifyCameraZeroWatt(switchState: String?, powerWatts: Double?) -> CameraCutoffState {
        let sw = switchState?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if sw == "on" { return .poweredOn }
        if sw == "off", let w = powerWatts, w.isFinite, w >= 0.0, w <= 0.5 {
            return .verifiedZeroWatt
        }
        return .unverified
    }

    private static func sha256Hex(_ text: String) -> String {
        let data = Array(text.utf8)
        #if canImport(CryptoKit)
        return SHA256.hash(data: Data(data)).map { String(format: "%02x", $0) }.joined()
        #else
        return pureSha256Hex(data)
        #endif
    }

    #if !canImport(CryptoKit)
    private static func pureSha256Hex(_ message: [UInt8]) -> String {
        let k: [UInt32] = [
            0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
            0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
            0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
            0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
            0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
            0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
            0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
            0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
        ]
        var h: [UInt32] = [0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19]
        var msg = message
        let bitLen = UInt64(msg.count) &* 8
        msg.append(0x80)
        while msg.count % 64 != 56 { msg.append(0) }
        for shift in stride(from: 56, through: 0, by: -8) {
            msg.append(UInt8((bitLen >> UInt64(shift)) & 0xFF))
        }
        func ror(_ x: UInt32, _ n: UInt32) -> UInt32 { (x >> n) | (x << (32 - n)) }
        var offset = 0
        while offset < msg.count {
            var w = [UInt32](repeating: 0, count: 64)
            for i in 0..<16 {
                let j = offset + i * 4
                w[i] = (UInt32(msg[j]) << 24) | (UInt32(msg[j + 1]) << 16) | (UInt32(msg[j + 2]) << 8) | UInt32(msg[j + 3])
            }
            for i in 16..<64 {
                let s0 = ror(w[i - 15], 7) ^ ror(w[i - 15], 18) ^ (w[i - 15] >> 3)
                let s1 = ror(w[i - 2], 17) ^ ror(w[i - 2], 19) ^ (w[i - 2] >> 10)
                w[i] = w[i - 16] &+ s0 &+ w[i - 7] &+ s1
            }
            var a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], hh = h[7]
            for i in 0..<64 {
                let S1 = ror(e, 6) ^ ror(e, 11) ^ ror(e, 25)
                let ch = (e & f) ^ ((~e) & g)
                let temp1 = hh &+ S1 &+ ch &+ k[i] &+ w[i]
                let S0 = ror(a, 2) ^ ror(a, 13) ^ ror(a, 22)
                let maj = (a & b) ^ (a & c) ^ (b & c)
                let temp2 = S0 &+ maj
                hh = g; g = f; f = e; e = d &+ temp1; d = c; c = b; b = a; a = temp1 &+ temp2
            }
            h[0] &+= a; h[1] &+= b; h[2] &+= c; h[3] &+= d; h[4] &+= e; h[5] &+= f; h[6] &+= g; h[7] &+= hh
            offset += 64
        }
        return h.map { String(format: "%08x", $0) }.joined()
    }
    #endif

    private static func computeRoot(_ leaves: [String]) -> String {
        guard !leaves.isEmpty else { return sha256Hex("empty") }
        var level = leaves
        while level.count > 1 {
            var next: [String] = []
            var i = 0
            while i < level.count {
                let left = level[i]
                let right = (i + 1 < level.count) ? level[i + 1] : left
                next.append(sha256Hex("\(left)|\(right)"))
                i += 2
            }
            level = next
        }
        return level[0]
    }

    public static func buildPassport(claims: [SafetyClaim], generatedAtMs: Int64) -> MerklePassport {
        let sorted = claims.sorted { $0.key.lowercased() < $1.key.lowercased() }
        let leaves = sorted.map { sha256Hex("\($0.key)=\($0.value)") }
        return MerklePassport(merkleRootHex: computeRoot(leaves), leafHashes: leaves, claims: sorted, generatedAtMs: generatedAtMs)
    }

    public static func verifyPassport(_ passport: MerklePassport) -> Bool {
        let expectedLeaves = passport.claims.sorted { $0.key.lowercased() < $1.key.lowercased() }
            .map { sha256Hex("\($0.key)=\($0.value)") }
        guard expectedLeaves == passport.leafHashes else { return false }
        let expectedRoot = computeRoot(expectedLeaves)
        let presented = passport.merkleRootHex.lowercased()
        guard expectedRoot.count == presented.count else { return false }
        var diff: UInt8 = 0
        for (a, b) in zip(expectedRoot.utf8, presented.utf8) { diff |= a ^ b }
        return diff == 0
    }
}
