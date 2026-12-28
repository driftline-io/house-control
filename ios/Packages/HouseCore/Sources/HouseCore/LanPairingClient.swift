import Foundation
#if canImport(CryptoKit)
import CryptoKit
#endif

public enum QrOnboardingPayload: Equatable, Sendable {
    case pairingLink(uri: String, host: String, port: Int, salt: String)
    case haUrl(String)
    case companionJson(baseUrl: String, token: String?)
    case invalid(String)

    public static func parse(_ raw: String) -> QrOnboardingPayload {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return .invalid("Empty QR code") }

        if trimmed.hasPrefix("{") {
            if let data = trimmed.data(using: .utf8),
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                let rawUrl = (obj["base_url"] as? String)
                    ?? (obj["haLocalUrl"] as? String)
                    ?? (obj["url"] as? String)
                    ?? ""
                let normalized = AppConfig.normalizeUrl(rawUrl, defaultHttps: !Endpoints.isLocalAddress(rawUrl))
                if !normalized.isEmpty {
                    let tok = (obj["token"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
                    return .companionJson(baseUrl: normalized, token: tok?.isEmpty == true ? nil : tok)
                }
            }
            return .invalid("Unrecognized JSON setup QR code")
        }

        if let pair = LanPairingClient.parsePairingUri(trimmed) {
            return .pairingLink(
                uri: "housepair://\(pair.host):\(pair.port)/\(pair.salt)",
                host: pair.host,
                port: pair.port,
                salt: pair.salt
            )
        }

        if trimmed.lowercased().hasPrefix("http://") || trimmed.lowercased().hasPrefix("https://") {
            let norm = AppConfig.normalizeUrl(trimmed, defaultHttps: !Endpoints.isLocalAddress(trimmed))
            if !norm.isEmpty && (norm.lowercased().hasPrefix("https://") || Endpoints.isLocalAddress(norm)) {
                return .haUrl(norm)
            }
            return .invalid("Remote QR links must use HTTPS")
        }

        return .invalid("QR code does not contain a Home Assistant URL or invite link")
    }
}

public struct LanPairingBundle: Codable, Sendable, Equatable {
    public let homeName: String
    public let haLocalUrl: String
    public let haRemoteUrl: String
    public let authMode: String
    public let oauthClientId: String
    public let llatToken: String?
    public let refreshToken: String?
    public let enable3d: Bool
    public let houseLocalUrl: String
    public let houseRemoteUrl: String
    public let homeWifiSsid: String
    public let inviteRole: String
    public let suggestedUiMode: String
    public let recommendedKidMode: Bool
}

private struct PakeChallengeResponse: Decodable {
    let v: Int
    let salt: String
    let serverPub: String
}

private struct PakeExchangeRequest: Encodable {
    let clientPub: String
    let clientProof: String
}

private struct EncryptedPairingEnvelope: Decodable {
    let v: Int
    let salt: String
    let iv: String
    let ciphertext: String
    let serverPub: String?
}

public enum LanPairingError: Error, LocalizedError, Equatable, Sendable {
    case invalidUri
    case invalidPin
    case network(String)
    case cryptoUnavailable

    public var errorDescription: String? {
        switch self {
        case .invalidUri: return "Enter a valid local pairing code (housepair://ip:port/token)."
        case .invalidPin: return "Enter the 6-digit PIN shown on the paired device."
        case .network(let msg): return msg
        case .cryptoUnavailable: return "Cryptography unavailable on this platform."
        }
    }
}

public enum LanPairingClient {
    public struct ParsedUri: Equatable, Sendable {
        public let host: String
        public let port: Int
        public let salt: String
    }

    public static func parsePairingUri(_ rawInput: String) -> ParsedUri? {
        var clean = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.lowercased().hasPrefix("housepair://") {
            clean = String(clean.dropFirst("housepair://".count))
        } else if clean.lowercased().hasPrefix("http://") {
            clean = String(clean.dropFirst("http://".count))
        } else {
            return nil
        }
        while clean.hasPrefix("/") { clean.removeFirst() }
        guard let slash = clean.firstIndex(of: "/") else { return nil }
        let hostPort = String(clean[..<slash])
        let salt = String(clean[clean.index(after: slash)...]).trimmingCharacters(in: .whitespacesAndNewlines)
        let isHex = salt.count >= 16 && salt.unicodeScalars.allSatisfy {
            (48...57).contains($0.value) || (97...102).contains($0.value) || (65...70).contains($0.value)
        }
        guard isHex else { return nil }
        guard let colon = hostPort.lastIndex(of: ":") else { return nil }
        let host = String(hostPort[..<colon]).trimmingCharacters(in: .whitespacesAndNewlines)
        guard let port = Int(String(hostPort[hostPort.index(after: colon)...])),
              (1...65535).contains(port),
              Endpoints.isLocalAddress("http://\(host)") else {
            return nil
        }
        return ParsedUri(host: host, port: port, salt: salt)
    }

    public static func receiveBundle(
        rawUri: String,
        pin: String,
        http: HAHTTPTransport
    ) async throws -> LanPairingBundle {
        #if canImport(CryptoKit)
        guard let parsed = parsePairingUri(rawUri) else { throw LanPairingError.invalidUri }
        let cleanPin = pin.filter(\.isNumber)
        guard cleanPin.count == 6 else { throw LanPairingError.invalidPin }

        let challengeUrl = URL(string: "http://\(parsed.host):\(parsed.port)/pair/\(parsed.salt)")!
        let r1 = try await http.send(HAHTTPRequest(url: challengeUrl, method: "GET", timeout: 8, followRedirects: false))
        guard r1.statusCode == 200 else {
            throw LanPairingError.network("Pairing refused (HTTP \(r1.statusCode))")
        }
        let challenge = try JSONDecoder().decode(PakeChallengeResponse.self, from: r1.data)
        guard challenge.v >= 2, let serverPubRaw = Data(base64Encoded: challenge.serverPub) else {
            throw LanPairingError.network("Device requires PAKE v2 pairing.")
        }

        let serverPub = try P256.KeyAgreement.PublicKey(derRepresentation: serverPubRaw)
        let clientPriv = P256.KeyAgreement.PrivateKey()
        let clientPubB64 = clientPriv.publicKey.derRepresentation.base64EncodedString()
        let sharedSecret = try clientPriv.sharedSecretFromKeyAgreement(with: serverPub)
        let sharedBytes = sharedSecret.withUnsafeBytes { Data($0) }

        let saltMaterial = Data("\(challenge.salt)|\(challenge.serverPub)|\(clientPubB64)".utf8)
        let hkdfSalt = Data(SHA256.hash(data: saltMaterial))
        let prkBytes = Data(HMAC<SHA256>.authenticationCode(for: sharedBytes, using: SymmetricKey(data: hkdfSalt)))
        var expandInput = Data("house-control-pake-v2:\(cleanPin)".utf8)
        expandInput.append(0x01)
        let keyBytes = Data(HMAC<SHA256>.authenticationCode(for: expandInput, using: SymmetricKey(data: prkBytes)))
        let sessionKey = SymmetricKey(data: keyBytes)

        let proofBytes = Data(HMAC<SHA256>.authenticationCode(for: Data("client-proof:\(challenge.salt)".utf8), using: sessionKey))
        let exchangeBody = try JSONEncoder().encode(
            PakeExchangeRequest(clientPub: clientPubB64, clientProof: proofBytes.base64EncodedString())
        )

        let exchUrl = URL(string: "http://\(parsed.host):\(parsed.port)/pair/\(parsed.salt)/exchange")!
        let r2 = try await http.send(HAHTTPRequest(
            url: exchUrl,
            method: "POST",
            headers: ["Content-Type": "application/json; charset=utf-8"],
            body: exchangeBody,
            timeout: 8,
            followRedirects: false
        ))
        if r2.statusCode == 401 { throw LanPairingError.network("Incorrect 6-digit PIN.") }
        if r2.statusCode == 429 { throw LanPairingError.network("Pairing locked after too many wrong PIN attempts.") }
        guard r2.statusCode == 200 else {
            throw LanPairingError.network("Pairing refused (HTTP \(r2.statusCode))")
        }

        let env = try JSONDecoder().decode(EncryptedPairingEnvelope.self, from: r2.data)
        guard let ivData = Data(base64Encoded: env.iv),
              let ctPlusTag = Data(base64Encoded: env.ciphertext),
              ctPlusTag.count > 16 else {
            throw LanPairingError.network("Corrupt pairing payload.")
        }
        let ct = ctPlusTag.dropLast(16)
        let tag = ctPlusTag.suffix(16)
        let nonce = try AES.GCM.Nonce(data: ivData)
        let sealedBox = try AES.GCM.SealedBox(nonce: nonce, ciphertext: ct, tag: tag)
        let aad = Data("housepair-v2:\(env.salt)".utf8)
        let plaintext = try AES.GCM.open(sealedBox, using: sessionKey, authenticating: aad)
        return try JSONDecoder().decode(LanPairingBundle.self, from: plaintext)
        #else
        throw LanPairingError.cryptoUnavailable
        #endif
    }
}
