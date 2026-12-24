import Foundation

public enum HaAuthError: Error, LocalizedError, Equatable, Sendable {
    case signedOut
    case invalidInput(String)
    case rejected(String)
    case httpError(Int)
    case missingToken

    public var errorDescription: String? {
        switch self {
        case .signedOut: return "Signed out of Home Assistant"
        case .invalidInput(let msg): return msg
        case .rejected(let msg): return msg
        case .httpError(let code): return "HTTP \(code)"
        case .missingToken: return "Home Assistant did not return an access token."
        }
    }
}

/// Encrypted WatchConnectivity credential sync payload passed from iPhone to Apple Watch.
public struct WatchCredentialPayload: Codable, Equatable, Sendable {
    public var homeName: String
    public var haLocalUrl: String
    public var haRemoteUrl: String
    public var authMode: String
    public var oauthClientId: String
    public var llatToken: String
    public var refreshToken: String
    public var accessToken: String
    public var issuedAtMs: Int64
    public var signedOut: Bool

    public init(
        homeName: String = "",
        haLocalUrl: String = "",
        haRemoteUrl: String = "",
        authMode: String = AppConfig.authToken,
        oauthClientId: String = "",
        llatToken: String = "",
        refreshToken: String = "",
        accessToken: String = "",
        issuedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        signedOut: Bool = false
    ) {
        self.homeName = homeName
        self.haLocalUrl = haLocalUrl
        self.haRemoteUrl = haRemoteUrl
        self.authMode = authMode
        self.oauthClientId = oauthClientId
        self.llatToken = llatToken
        self.refreshToken = refreshToken
        self.accessToken = accessToken
        self.issuedAtMs = issuedAtMs
        self.signedOut = signedOut
    }
}

/// Authenticates with Home Assistant via either:
/// 1. Long-Lived Access Token (recommended for self-hosted / LAN), or
/// 2. Home Assistant OAuth2 IndieAuth (via `ASWebAuthenticationSession` on iOS).
public actor HaAuth {
    private static let refreshKey = "ha-refresh"
    private static let llatKey = "ha-llat"
    private static let homeTokenPrefix = "home-token-"
    private static let homeRefreshPrefix = "home-refresh-"

    private let http: HAHTTPTransport
    private let secrets: SecretStore
    private let configStore: AppConfigStore
    public let redirectURI: String

    private var accessToken: String?
    private var expiresAtMs: Int64 = 0
    private var pendingState: String?
    private var pendingStateIssuedAtMs: Int64 = 0
    private static let oauthStateTtlMs: Int64 = 5 * 60 * 1000
    private var _signedIn: Bool
    private var _lastError: String?

    public init(
        http: HAHTTPTransport = URLSessionHTTPTransport(),
        secrets: SecretStore,
        configStore: AppConfigStore,
        authScheme: String = "housecontrol"
    ) {
        self.http = http
        self.secrets = secrets
        self.configStore = configStore
        self.redirectURI = "\(authScheme)://auth"
        self._signedIn = secrets.get(Self.llatKey) != nil || secrets.get(Self.refreshKey) != nil
    }

    public var signedIn: Bool { _signedIn }
    public var lastError: String? { _lastError }
    public func hasLongLivedToken() -> Bool { secrets.get(Self.llatKey) != nil }

    /// Verifies a Home Assistant URL + Long-Lived Access Token against `/api/config`.
    /// Returns HA `location_name` if available.
    public func testConnection(baseURL: String, token: String) async -> Result<String, Error> {
        let base = AppConfig.normalizeUrl(baseURL)
        let cleanToken = token.trimmingCharacters(in: .whitespacesAndNewlines)
        if base.isBlank {
            return .failure(HaAuthError.invalidInput("Enter a Home Assistant URL."))
        }
        if cleanToken.isBlank {
            return .failure(HaAuthError.invalidInput("Enter a Long-Lived Access Token."))
        }
        guard let url = URL(string: "\(base)/api/config") else {
            return .failure(HaAuthError.invalidInput("Invalid Home Assistant URL."))
        }
        if !Endpoints.isLocalAddress(base) && !base.lowercased().hasPrefix("https://") {
            return .failure(HaAuthError.invalidInput("Remote Home Assistant connections require HTTPS."))
        }
        do {
            let res = try await http.send(
                HAHTTPRequest(
                    url: url,
                    method: "GET",
                    headers: ["Authorization": "Bearer \(cleanToken)"],
                    timeout: 10
                )
            )
            if res.statusCode == 401 {
                return .failure(HaAuthError.rejected("Token was rejected (HTTP 401). Check your Long-Lived Access Token."))
            }
            if !res.isSuccessful {
                return .failure(HaAuthError.rejected("Home Assistant returned HTTP \(res.statusCode)."))
            }
            if let obj = try? JSONValue.parse(res.data).objectValue,
               let location = obj.str("location_name"),
               !location.isBlank {
                return .success(location)
            }
            return .success("Home Assistant")
        } catch {
            return .failure(error)
        }
    }

    public func saveLongLivedToken(_ token: String) {
        let clean = token.trimmingCharacters(in: .whitespacesAndNewlines)
        secrets.put(Self.llatKey, value: clean)
        secrets.put(Self.refreshKey, value: nil)
        accessToken = nil
        expiresAtMs = 0
        _lastError = nil
        _signedIn = true
    }

    public func saveHomeToken(homeId: String, token: String) {
        let clean = token.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        secrets.put("\(Self.homeTokenPrefix)\(homeId)", value: clean)
        secrets.put("\(Self.homeRefreshPrefix)\(homeId)", value: nil)
    }

    public func homeToken(homeId: String) -> String? {
        guard let raw = secrets.get("\(Self.homeTokenPrefix)\(homeId)")?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else { return nil }
        return raw
    }

    private func homeRefreshToken(homeId: String) -> String? {
        guard let raw = secrets.get("\(Self.homeRefreshPrefix)\(homeId)")?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else { return nil }
        return raw
    }

    public func deleteHomeToken(homeId: String) {
        secrets.put("\(Self.homeTokenPrefix)\(homeId)", value: nil)
        secrets.put("\(Self.homeRefreshPrefix)\(homeId)", value: nil)
    }

    /// Backs up active LLAT or OAuth refresh token under `previousHomeId` and activates `targetHomeId`'s Keychain credentials.
    public func activateHomeProfileToken(previousHomeId: String?, targetHomeId: String) -> Bool {
        if let prev = previousHomeId, !prev.isBlank {
            if let cur = secrets.get(Self.llatKey)?.trimmingCharacters(in: .whitespacesAndNewlines),
               !cur.isEmpty,
               homeToken(homeId: prev) == nil {
                secrets.put("\(Self.homeTokenPrefix)\(prev)", value: cur)
            } else if let curRefresh = secrets.get(Self.refreshKey)?.trimmingCharacters(in: .whitespacesAndNewlines),
                      !curRefresh.isEmpty,
                      homeRefreshToken(homeId: prev) == nil {
                secrets.put("\(Self.homeRefreshPrefix)\(prev)", value: curRefresh)
            }
        }
        if let nextTok = homeToken(homeId: targetHomeId) {
            saveLongLivedToken(nextTok)
            return true
        }
        if let nextRefresh = homeRefreshToken(homeId: targetHomeId) {
            secrets.put(Self.refreshKey, value: nextRefresh)
            secrets.put(Self.llatKey, value: nil)
            accessToken = nil
            expiresAtMs = 0
            _lastError = nil
            _signedIn = true
            return true
        }
        return false
    }

    /// Camera-free passive `/api/states` poll for a saved Care-Home profile. Enforces HTTPS on non-local URLs.
    public func fetchCareHomeStates(profile: HomeProfile) async -> Result<[Entity], Error> {
        guard let tok = homeToken(homeId: profile.id) else {
            return .failure(HaAuthError.missingToken)
        }
        let candidates = [profile.haLocalUrl, profile.haRemoteUrl]
            .map { AppConfig.normalizeUrl($0) }
            .filter { !$0.isBlank }
        guard !candidates.isEmpty else {
            return .failure(HaAuthError.invalidInput("No URL configured for \(profile.name)"))
        }
        let iso = ISO8601DateFormatter()
        iso.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        let isoFallback = ISO8601DateFormatter()
        var lastErr: Error = HaAuthError.rejected("Unable to reach \(profile.name)")

        for base in candidates {
            if !Endpoints.isLocalAddress(base) && !base.lowercased().hasPrefix("https://") {
                lastErr = HaAuthError.invalidInput("Remote care-home URL requires HTTPS")
                continue
            }
            guard let url = URL(string: "\(base)/api/states") else { continue }
            do {
                let res = try await http.send(
                    HAHTTPRequest(
                        url: url,
                        method: "GET",
                        headers: ["Authorization": "Bearer \(tok)"],
                        timeout: 10
                    )
                )
                guard res.isSuccessful else {
                    lastErr = HaAuthError.httpError(res.statusCode)
                    continue
                }
                guard let arr = try JSONValue.parse(res.data).arrayValue else { continue }
                let entities: [Entity] = arr.compactMap { el in
                    guard let obj = el.objectValue,
                          let id = obj.str("entity_id") else { return nil }
                    let st = obj.str("state") ?? "unknown"
                    let attrs = obj["attributes"]?.objectValue ?? [:]
                    let lcSec: Double = {
                        guard let raw = obj.str("last_changed") else { return 0 }
                        if let d = iso.date(from: raw) ?? isoFallback.date(from: raw) {
                            return d.timeIntervalSince1970
                        }
                        return 0
                    }()
                    return Entity(id: id, state: st, attrs: attrs, lastChanged: lcSec)
                }
                return .success(entities)
            } catch {
                lastErr = error
            }
        }
        return .failure(lastErr)
    }

    /// Exports active HA credentials for encrypted iPhone -> Apple Watch `WatchConnectivity` sync.
    public func exportForWatchSync(config: AppConfig, homeName: String) -> WatchCredentialPayload? {
        guard _signedIn, config.hasHaUrl else { return nil }
        let llat = secrets.get(Self.llatKey)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let refresh = secrets.get(Self.refreshKey)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !llat.isEmpty || !refresh.isEmpty else { return nil }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let curAccess = (nowMs < expiresAtMs - 60_000) ? (accessToken ?? "") : ""
        return WatchCredentialPayload(
            homeName: homeName,
            haLocalUrl: config.haLocalUrl,
            haRemoteUrl: config.haRemoteUrl,
            authMode: !llat.isEmpty ? AppConfig.authToken : AppConfig.authOAuth,
            oauthClientId: config.oauthClientId,
            llatToken: llat,
            refreshToken: refresh,
            accessToken: curAccess,
            issuedAtMs: nowMs,
            signedOut: false
        )
    }

    /// Applies credentials synced from the paired iPhone into this watch's Keychain + config store.
    @discardableResult
    public func importFromWatchSync(_ payload: WatchCredentialPayload, configStore: AppConfigStore) -> Bool {
        if payload.signedOut {
            forget()
            configStore.clearHouseholdDataOnSignOut()
            return false
        }
        let local = AppConfig.normalizeUrl(payload.haLocalUrl, defaultHttps: false)
        let remote = AppConfig.normalizeUrl(payload.haRemoteUrl, defaultHttps: true)
        guard !local.isEmpty || !remote.isEmpty else { return false }
        let llat = payload.llatToken.trimmingCharacters(in: .whitespacesAndNewlines)
        let refresh = payload.refreshToken.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !llat.isEmpty || !refresh.isEmpty else { return false }

        secrets.put(Self.llatKey, value: llat.isEmpty ? nil : llat)
        secrets.put(Self.refreshKey, value: refresh.isEmpty ? nil : refresh)
        let cleanAccess = payload.accessToken.trimmingCharacters(in: .whitespacesAndNewlines)
        self.accessToken = cleanAccess.isEmpty ? nil : cleanAccess
        self.expiresAtMs = cleanAccess.isEmpty ? 0 : Int64(Date().timeIntervalSince1970 * 1000) + 20 * 60 * 1000
        self._lastError = nil
        self._signedIn = true

        configStore.update { cfg in
            if !payload.homeName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                cfg.homeName = payload.homeName.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            cfg.haLocalUrl = local
            cfg.haRemoteUrl = remote
            cfg.authMode = !llat.isEmpty ? AppConfig.authToken : payload.authMode
            cfg.oauthClientId = payload.oauthClientId.trimmingCharacters(in: .whitespacesAndNewlines)
            cfg.setupComplete = true
        }
        return true
    }

    public func loginURL() throws -> URL {
        let cfg = configStore.current
        let base = cfg.haAuthBase
        guard !base.isBlank else {
            throw HaAuthError.invalidInput("Home Assistant URL is not configured.")
        }
        if !Endpoints.isLocalAddress(base) && !base.lowercased().hasPrefix("https://") {
            throw HaAuthError.invalidInput("Remote Home Assistant sign-in requires HTTPS.")
        }
        guard !cfg.oauthClientId.isBlank else {
            throw HaAuthError.invalidInput("OAuth Client ID URL is required for OAuth sign-in.")
        }
        let state = Self.randomHex(bytes: 16)
        pendingState = state
        pendingStateIssuedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
        guard var comps = URLComponents(string: "\(base)/auth/authorize") else {
            throw HaAuthError.invalidInput("Invalid Home Assistant URL.")
        }
        comps.queryItems = [
            URLQueryItem(name: "response_type", value: "code"),
            URLQueryItem(name: "client_id", value: cfg.oauthClientId),
            URLQueryItem(name: "redirect_uri", value: redirectURI),
            URLQueryItem(name: "state", value: state),
        ]
        guard let url = comps.url else {
            throw HaAuthError.invalidInput("Could not construct Home Assistant login URL.")
        }
        return url
    }

    public func finish(callbackURL: URL) async {
        let comps = URLComponents(url: callbackURL, resolvingAgainstBaseURL: false)
        let code = comps?.queryItems?.first(where: { $0.name == "code" })?.value
        let state = comps?.queryItems?.first(where: { $0.name == "state" })?.value
        let expected = pendingState
        let issuedAt = pendingStateIssuedAtMs
        pendingState = nil
        pendingStateIssuedAtMs = 0
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        guard let code, let expected, !code.isBlank, state == expected,
              issuedAt > 0, nowMs - issuedAt <= Self.oauthStateTtlMs else {
            _lastError = "Sign-in expired or was not finished."
            return
        }
        let cfg = configStore.current
        let base = cfg.haAuthBase
        if !Endpoints.isLocalAddress(base) && !base.lowercased().hasPrefix("https://") {
            _lastError = "Remote Home Assistant sign-in requires HTTPS."
            return
        }
        do {
            try await grant(
                base: base,
                formParams: [
                    ("grant_type", "authorization_code"),
                    ("code", code),
                    ("client_id", cfg.oauthClientId),
                ],
                keepRefresh: true
            )
            secrets.put(Self.llatKey, value: nil)
            _lastError = nil
            _signedIn = true
        } catch {
            _lastError = "Home Assistant did not accept the sign-in (\(error.localizedDescription))."
        }
    }

    public func token() async throws -> String {
        if let llat = secrets.get(Self.llatKey) {
            return llat
        }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        if let access = accessToken, nowMs < expiresAtMs - 60_000 {
            return access
        }
        guard let refresh = secrets.get(Self.refreshKey) else {
            throw HaAuthError.signedOut
        }
        let cfg = configStore.current
        guard !cfg.haAuthBase.isBlank else {
            throw HaAuthError.signedOut
        }
        try await grant(
            base: cfg.haAuthBase,
            formParams: [
                ("grant_type", "refresh_token"),
                ("refresh_token", refresh),
                ("client_id", cfg.oauthClientId),
            ],
            keepRefresh: false
        )
        guard let access = accessToken else {
            throw HaAuthError.missingToken
        }
        return access
    }

    public func invalidate() {
        accessToken = nil
        expiresAtMs = 0
    }

    public func signOut() async {
        let refresh = secrets.get(Self.refreshKey)
        let base = configStore.current.haAuthBase
        if let refresh, !base.isBlank,
           (Endpoints.isLocalAddress(base) || base.lowercased().hasPrefix("https://")),
           let url = URL(string: "\(base)/auth/revoke") {
            let body = Self.formEncode([("token", refresh)])
            _ = try? await http.send(
                HAHTTPRequest(
                    url: url,
                    method: "POST",
                    headers: ["Content-Type": "application/x-www-form-urlencoded"],
                    body: body
                )
            )
        }
        forget()
    }

    private func forget() {
        secrets.put(Self.refreshKey, value: nil)
        secrets.put(Self.llatKey, value: nil)
        accessToken = nil
        expiresAtMs = 0
        pendingState = nil
        pendingStateIssuedAtMs = 0
        _signedIn = false
    }

    private func grant(base: String, formParams: [(String, String)], keepRefresh: Bool) async throws {
        if !Endpoints.isLocalAddress(base) && !base.lowercased().hasPrefix("https://") {
            throw HaAuthError.invalidInput("Remote Home Assistant authentication requires HTTPS.")
        }
        guard let url = URL(string: "\(base)/auth/token") else {
            throw HaAuthError.invalidInput("Invalid token URL")
        }
        let res = try await http.send(
            HAHTTPRequest(
                url: url,
                method: "POST",
                headers: ["Content-Type": "application/x-www-form-urlencoded"],
                body: Self.formEncode(formParams)
            )
        )
        if res.statusCode == 400 && !keepRefresh {
            forget()
            throw HaAuthError.signedOut
        }
        guard res.isSuccessful else {
            throw HaAuthError.httpError(res.statusCode)
        }
        guard let obj = try JSONValue.parse(res.data).objectValue,
              let access = obj.str("access_token") else {
            throw HaAuthError.missingToken
        }
        let expiresIn = obj.int64("expires_in") ?? 1800
        self.accessToken = access
        self.expiresAtMs = Int64(Date().timeIntervalSince1970 * 1000) + expiresIn * 1000
        if keepRefresh, let refresh = obj.str("refresh_token") {
            secrets.put(Self.refreshKey, value: refresh)
        }
    }

    private static func formEncode(_ params: [(String, String)]) -> Data {
        var allowed = CharacterSet.urlQueryAllowed
        allowed.remove(charactersIn: "+&=?")
        let str = params.map { key, value in
            let k = key.addingPercentEncoding(withAllowedCharacters: allowed) ?? key
            let v = value.addingPercentEncoding(withAllowedCharacters: allowed) ?? value
            return "\(k)=\(v)"
        }.joined(separator: "&")
        return Data(str.utf8)
    }

    private static func randomHex(bytes: Int) -> String {
        var rng = SystemRandomNumberGenerator()
        return (0..<bytes).map { _ in
            String(format: "%02x", UInt8.random(in: 0...255, using: &rng))
        }.joined()
    }
}
