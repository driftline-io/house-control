import Foundation

/// Resolves LAN vs. remote URLs dynamically from `AppConfigStore`.
/// When both LAN and remote URLs are configured, probes the LAN HA address once per network change
/// and validates that `/manifest.json` actually belongs to Home Assistant (blocking captive-portal spoofing).
public actor Endpoints {
    private let configStore: AppConfigStore
    private let http: HAHTTPTransport
    private var home: Bool?

    public init(configStore: AppConfigStore, http: HAHTTPTransport = URLSessionHTTPTransport()) {
        self.configStore = configStore
        self.http = http
    }

    public func reset() {
        home = nil
    }

    public func currentConfig() -> AppConfig {
        configStore.current
    }

    /// Strict origin equality check (`scheme`, `host`, `port`), rejecting embedded `user:pass@` authority spoofing.
    public static func isSameOrigin(_ urlString: String, base baseUrl: String) -> Bool {
        guard let u = URLComponents(string: urlString),
              let b = URLComponents(string: baseUrl),
              let us = u.scheme?.lowercased(), let bs = b.scheme?.lowercased(),
              let uh = u.host?.lowercased(), let bh = b.host?.lowercased(),
              (u.user ?? "").isEmpty, (u.password ?? "").isEmpty,
              (b.user ?? "").isEmpty, (b.password ?? "").isEmpty else {
            return false
        }
        let up = u.port ?? (us == "https" ? 443 : 80)
        let bp = b.port ?? (bs == "https" ? 443 : 80)
        return us == bs && uh == bh && up == bp
    }

    /// True when `urlString` targets a strict RFC1918 / ULA / link-local / loopback / `.local` address without `user:pass@`.
    public static func isLocalAddress(_ urlString: String) -> Bool {
        guard let comps = URLComponents(string: urlString),
              (comps.user ?? "").isEmpty,
              (comps.password ?? "").isEmpty,
              let hostRaw = comps.host?.lowercased() else { return false }
        let host = hostRaw.trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
        if host == "localhost" || host == "127.0.0.1" || host == "::1"
            || host.hasSuffix(".local") || host.hasSuffix(".lan") || host.hasSuffix(".home") || host.hasSuffix(".internal")
            || (!host.contains(".") && !host.contains(":")) {
            return true
        }
        let cleanHost = host.hasPrefix("::ffff:") ? String(host.dropFirst(7)) : host
        if isLocalIPv6Host(host) {
            return true
        }
        let rawParts = cleanHost.split(separator: ".", omittingEmptySubsequences: false)
        if rawParts.count == 4 {
            var octets: [Int] = []
            for part in rawParts {
                guard !part.isEmpty, part.count <= 3,
                      !(part.count > 1 && part.hasPrefix("0")),
                      part.allSatisfy({ $0.isASCII && $0.isNumber }),
                      let v = Int(part), (0...255).contains(v) else { return false }
                octets.append(v)
            }
            let a = octets[0], b = octets[1]
            if a == 10 || a == 127 { return true }
            if a == 169 && b == 254 { return true }
            if a == 192 && b == 168 { return true }
            if a == 172 && (16...31).contains(b) { return true }
        }
        return false
    }

    private static func isLocalIPv6Host(_ raw: String) -> Bool {
        let clean = raw.split(separator: "%", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? raw
        guard clean.contains(":") else { return false }
        let hexSet = CharacterSet(charactersIn: "0123456789abcdef:")
        guard clean.unicodeScalars.allSatisfy({ hexSet.contains($0) }) else { return false }
        let first = String(clean.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false).first ?? "")
        guard !first.isEmpty, first.count <= 4, let value = UInt16(first, radix: 16) else { return false }
        return (value >= 0xFC00 && value <= 0xFDFF) || ((value & 0xFFC0) == 0xFE80)
    }

    /// Validates that a `/manifest.json` response actually belongs to Home Assistant (not a captive-portal HTML 200).
    public static func isValidHaManifest(contentType: String?, data: Data) -> Bool {
        guard !data.isEmpty, data.count <= 64_000 else { return false }
        if let ct = contentType?.lowercased(), !ct.contains("json") && !ct.contains("manifest") {
            return false
        }
        guard let obj = try? JSONValue.parse(data).objectValue else { return false }
        let name = obj.str("name") ?? ""
        let shortName = obj.str("short_name") ?? ""
        let startUrl = obj.str("start_url") ?? ""
        let isHa = name.localizedCaseInsensitiveContains("Home Assistant")
            || shortName.caseInsensitiveCompare("Assistant") == .orderedSame
        return isHa && !startUrl.isBlank
    }

    /// True only when `urlString` is HTTPS and strictly matches a configured trusted remote origin.
    public func isTrustedCompanionOrigin(_ urlString: String) -> Bool {
        guard let comps = URLComponents(string: urlString),
              comps.scheme?.lowercased() == "https",
              (comps.user ?? "").isEmpty,
              (comps.password ?? "").isEmpty else {
            return false
        }
        let cfg = configStore.current
        return (!cfg.haRemoteUrl.isBlank && Self.isSameOrigin(urlString, base: cfg.haRemoteUrl))
            || (!cfg.houseRemoteUrl.isBlank && Self.isSameOrigin(urlString, base: cfg.houseRemoteUrl))
    }

    public func atHome() async -> Bool {
        let cfg = configStore.current
        let lan = cfg.haLocalUrl
        let remote = cfg.haRemoteUrl
        if lan.isBlank { return false }
        if remote.isBlank { return true }
        if let cached = home { return cached }
        guard let url = URL(string: "\(lan)/manifest.json") else {
            home = false
            return false
        }
        let ok: Bool
        do {
            let res = try await http.send(HAHTTPRequest(url: url, method: "GET", timeout: 1.5))
            let ct = res.headers.first { $0.key.caseInsensitiveCompare("Content-Type") == .orderedSame }?.value
            ok = res.statusCode == 200 && Self.isValidHaManifest(contentType: ct, data: res.data)
        } catch {
            ok = false
        }
        home = ok
        return ok
    }

    /// Active Home Assistant base URL (LAN when reachable, else remote). Empty if not configured.
    public func ha() async -> String {
        let cfg = configStore.current
        if cfg.haLocalUrl.isBlank { return cfg.haRemoteUrl }
        if cfg.haRemoteUrl.isBlank { return cfg.haLocalUrl }
        return await atHome() ? cfg.haLocalUrl : cfg.haRemoteUrl
    }

    /// Active 3D / companion server base URL, or nil when 3D is disabled or unconfigured.
    public func house() async -> String? {
        let cfg = configStore.current
        if !cfg.hasHouseServer { return nil }
        if cfg.houseLocalUrl.isBlank { return cfg.houseRemoteUrl }
        if cfg.houseRemoteUrl.isBlank { return cfg.houseLocalUrl }
        return await atHome() ? cfg.houseLocalUrl : cfg.houseRemoteUrl
    }

    /// Preferred optional companion server URL, or nil when disabled.
    public func houseRemoteOrLocal() -> String? {
        let cfg = configStore.current
        if !cfg.hasHouseServer { return nil }
        if !cfg.houseRemoteUrl.isBlank { return cfg.houseRemoteUrl }
        return cfg.houseLocalUrl.nilIfBlank
    }

    public func otaBase() -> String? {
        configStore.current.effectiveOtaUrl.nilIfBlank
    }
}
