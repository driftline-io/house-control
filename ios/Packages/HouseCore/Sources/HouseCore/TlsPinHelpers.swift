import Foundation
#if canImport(Security)
import Security
#endif
#if canImport(CryptoKit)
import CryptoKit
#endif

/// KeyValueStore adapter backed by `SecretStore` (Keychain on iOS/watchOS) with one-time
/// transparent migration from a legacy UserDefaults `KeyValueStore` (deleting the old copy).
public final class SecretKeyValueStore: KeyValueStore, @unchecked Sendable {
    private let secrets: SecretStore
    private let legacy: KeyValueStore?

    public init(secrets: SecretStore, legacy: KeyValueStore? = nil) {
        self.secrets = secrets
        self.legacy = legacy
    }

    public func string(forKey key: String) -> String? {
        if let val = secrets.get(key) {
            return val
        }
        if let legacyVal = legacy?.string(forKey: key) {
            secrets.put(key, value: legacyVal)
            legacy?.set(nil, forKey: key)
            return legacyVal
        }
        return nil
    }

    public func set(_ value: String?, forKey key: String) {
        secrets.put(key, value: value)
        if value != nil { legacy?.set(nil, forKey: key) }
    }
}

/// SPKI SHA-256 helpers supporting both `"spki:<hex>"` pins (surviving cert renewals with same key)
/// and legacy 64-hex leaf DER pins.
public enum TlsSpkiPinHelper {
    public static let spkiPrefix = "spki:"

    public static func evaluatePinDecision(
        host: String,
        port: Int,
        presentedSpkiHex: String?,
        presentedLeafHex: String?,
        pins: [String: EnergyArbiterAndReliability.TlsCertPin]
    ) -> (decision: TlsChallengeDecision, shouldMigrateToSpki: String?) {
        let key = TlsPinEvaluator.hostPortKey(host: host, port: port)
        guard let pin = pins[key] else {
            return (.useSystemTrust, nil)
        }
        let expected = pin.sha256Hex.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if expected.hasPrefix(spkiPrefix) {
            guard let spki = presentedSpkiHex?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
                  !spki.isEmpty else {
                return (.rejectPinMismatch, nil)
            }
            let normalizedSpki = spki.hasPrefix(spkiPrefix) ? spki : "\(spkiPrefix)\(spki)"
            return (constantTimeEquals(expected, normalizedSpki) ? .acceptPinned : .rejectPinMismatch, nil)
        }
        guard let leaf = presentedLeafHex?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              !leaf.isEmpty else {
            return (.rejectPinMismatch, nil)
        }
        guard constantTimeEquals(expected, leaf) else {
            return (.rejectPinMismatch, nil)
        }
        let migrate = presentedSpkiHex.flatMap { raw -> String? in
            let clean = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            guard !clean.isEmpty else { return nil }
            return clean.hasPrefix(spkiPrefix) ? clean : "\(spkiPrefix)\(clean)"
        }
        return (.acceptPinned, migrate)
    }

    private static func constantTimeEquals(_ a: String, _ b: String) -> Bool {
        let ua = Array(a.utf8)
        let ub = Array(b.utf8)
        guard ua.count == ub.count else { return false }
        var diff: UInt8 = 0
        for i in 0..<ua.count { diff |= ua[i] ^ ub[i] }
        return diff == 0
    }

    #if canImport(Security) && canImport(CryptoKit)
    private static let rsa2048SpkiHeader: [UInt8] = [
        0x30, 0x82, 0x01, 0x22, 0x30, 0x0d, 0x06, 0x09, 0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x01,
        0x01, 0x05, 0x00, 0x03, 0x82, 0x01, 0x0f, 0x00,
    ]
    private static let ecP256SpkiHeader: [UInt8] = [
        0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x02, 0x01, 0x06, 0x08, 0x2a,
        0x86, 0x48, 0xce, 0x3d, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00,
    ]
    private static let ecP384SpkiHeader: [UInt8] = [
        0x30, 0x76, 0x30, 0x10, 0x06, 0x07, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x02, 0x01, 0x06, 0x05, 0x2b,
        0x81, 0x04, 0x00, 0x22, 0x03, 0x62, 0x00,
    ]

    public static func spkiSha256Hex(for certificate: SecCertificate) -> String? {
        guard let key = SecCertificateCopyKey(certificate),
              let rawData = SecKeyCopyExternalRepresentation(key, nil) as Data?,
              let attrs = SecKeyCopyAttributes(key) as? [CFString: Any],
              let keyType = attrs[kSecAttrKeyType] as? String,
              let keySize = attrs[kSecAttrKeySizeInBits] as? Int else {
            return nil
        }
        let header: [UInt8]
        if keyType == (kSecAttrKeyTypeECSECPrimeRandom as String) && keySize == 256 {
            header = ecP256SpkiHeader
        } else if keyType == (kSecAttrKeyTypeECSECPrimeRandom as String) && keySize == 384 {
            header = ecP384SpkiHeader
        } else if keyType == (kSecAttrKeyTypeRSA as String) && keySize == 2048 {
            header = rsa2048SpkiHeader
        } else {
            return nil
        }
        var spki = Data(header)
        spki.append(rawData)
        return spkiPrefix + SHA256.hash(data: spki).map { String(format: "%02x", $0) }.joined()
    }
    #endif
}
