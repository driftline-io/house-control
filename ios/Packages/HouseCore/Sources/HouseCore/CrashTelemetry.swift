import Foundation

// MARK: - Privacy-First Redactor

public enum TelemetryRedactor {
    private static let patterns: [(String, String)] = [
        (#"(?i)Bearer\s+[A-Za-z0-9._~+/=-]+"#, "Bearer [REDACTED]"),
        (#"eyJ[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]*"#, "[JWT_REDACTED]"),
        (#"(?i)("(?:access_token|refresh_token|llatToken|client_secret|password|pin|token|authorization|webhook|dsn)"\s*:\s*)"[^"]*""#, #"$1"[REDACTED]""#),
        (#"(?i)([?&](?:token|access_token|refresh_token|authSig|api_key|key|sig|secret|password|pin|code)=)[^&\s"'<>]+"#, "$1[REDACTED]"),
        (#"(?i)(?:https?|wss?)://[^\s"'<>]+"#, "[URL_REDACTED]"),
        (#"\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?\b"#, "[IP_REDACTED]"),
        (#"\[?(?:[0-9a-fA-F]{1,4}:){2,7}[0-9a-fA-F]{0,4}(?:%[A-Za-z0-9_.-]+)?\]?(?::\d{1,5})?"#, "[IP6_REDACTED]"),
        (#"(-?\d{1,3}\.\d{4,})\s*,\s*(-?\d{1,3}\.\d{4,})"#, "[COORDS_REDACTED]"),
        (#"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"#, "[EMAIL_REDACTED]"),
    ]

    public static func redact(_ raw: String, maxLength: Int = 16_000) -> String {
        guard !raw.isEmpty else { return "" }
        var s = raw
        for (pattern, replacement) in patterns {
            if let regex = try? NSRegularExpression(pattern: pattern) {
                let range = NSRange(s.startIndex..<s.endIndex, in: s)
                s = regex.stringByReplacingMatches(in: s, range: range, withTemplate: replacement)
            }
        }
        if s.count > maxLength {
            return String(s.prefix(maxLength)) + "\n...[TRUNCATED]"
        }
        return s
    }
}

// MARK: - Models

public struct TelemetryBreadcrumb: Codable, Equatable, Sendable {
    public var timestampMs: Int64
    public var category: String
    public var message: String

    public init(timestampMs: Int64, category: String, message: String) {
        self.timestampMs = timestampMs
        self.category = category
        self.message = message
    }
}

public struct CrashReport: Codable, Equatable, Identifiable, Sendable {
    public var id: String
    public var timestampMs: Int64
    public var kind: String // "uncaught", "unexpected_exit", "metric_diagnostic", "non_fatal", "test"
    public var platform: String
    public var appVersion: String
    public var buildNumber: String
    public var osVersion: String
    public var deviceModel: String
    public var exceptionType: String
    public var message: String
    public var stackTrace: String
    public var breadcrumbs: [TelemetryBreadcrumb]
    public var uploaded: Bool

    public init(
        id: String = UUID().uuidString,
        timestampMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        kind: String,
        platform: String = "ios",
        appVersion: String = "1.0",
        buildNumber: String = "1",
        osVersion: String = "",
        deviceModel: String = "",
        exceptionType: String,
        message: String,
        stackTrace: String,
        breadcrumbs: [TelemetryBreadcrumb] = [],
        uploaded: Bool = false
    ) {
        self.id = id
        self.timestampMs = timestampMs
        self.kind = kind
        self.platform = platform
        self.appVersion = appVersion
        self.buildNumber = buildNumber
        self.osVersion = osVersion
        self.deviceModel = deviceModel
        self.exceptionType = TelemetryRedactor.redact(exceptionType, maxLength: 180)
        self.message = TelemetryRedactor.redact(message, maxLength: 600)
        self.stackTrace = TelemetryRedactor.redact(stackTrace, maxLength: 14_000)
        self.breadcrumbs = breadcrumbs
        self.uploaded = uploaded
    }
}

// MARK: - Sentry Envelope v7 Support

public struct ParsedSentryDsn: Equatable, Sendable {
    public let publicKey: String
    public let hostWithPort: String
    public let projectId: String
    public let envelopeURL: URL

    public func authHeader(clientName: String) -> String {
        "Sentry sentry_version=7, sentry_client=\(clientName), sentry_key=\(publicKey)"
    }

    public static func parse(_ rawDsn: String) -> ParsedSentryDsn? {
        let trimmed = rawDsn.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let comps = URLComponents(string: trimmed),
              comps.scheme?.lowercased() == "https",
              let key = comps.user?.trimmingCharacters(in: .whitespacesAndNewlines), !key.isEmpty,
              let host = comps.host?.trimmingCharacters(in: .whitespacesAndNewlines), !host.isEmpty else {
            return nil
        }
        let pathParts = comps.path.split(separator: "/").map(String.init)
        guard let projectId = pathParts.last, !projectId.isEmpty else { return nil }
        let baseParts = pathParts.dropLast()
        let basePath = baseParts.isEmpty ? "" : "/" + baseParts.joined(separator: "/")
        let portPart = comps.port.map { ":\($0)" } ?? ""
        let hostWithPort = "\(host)\(portPart)"
        guard let envelopeURL = URL(string: "https://\(hostWithPort)\(basePath)/api/\(projectId)/envelope/") else {
            return nil
        }
        return ParsedSentryDsn(
            publicKey: key,
            hostWithPort: hostWithPort,
            projectId: projectId,
            envelopeURL: envelopeURL
        )
    }
}

public enum SentryEnvelopeBuilder {
    public static func buildEnvelope(for report: CrashReport) -> Data? {
        let tsDate = Date(timeIntervalSince1970: Double(report.timestampMs) / 1000.0)
        let isoTs = DomainFormatterCache.shared.formatISO8601(tsDate, fractional: false)
        let cleanId = report.id.replacingOccurrences(of: "-", with: "").lowercased()
        let eventId = String(cleanId.prefix(32)).padding(toLength: 32, withPad: "0", startingAt: 0)

        let envelopeHeader: [String: Any] = [
            "event_id": eventId,
            "sent_at": isoTs,
        ]
        let itemHeader: [String: Any] = ["type": "event"]
        let crumbDicts: [[String: Any]] = report.breadcrumbs.suffix(20).map { b in
            [
                "timestamp": DomainFormatterCache.shared.formatISO8601(Date(timeIntervalSince1970: Double(b.timestampMs) / 1000.0), fractional: false),
                "category": b.category,
                "message": b.message,
            ]
        }
        let itemPayload: [String: Any] = [
            "event_id": eventId,
            "timestamp": isoTs,
            "platform": "cocoa",
            "level": (report.kind == "uncaught" || report.kind == "unexpected_exit") ? "fatal" : "error",
            "release": "house-console-ios@\(report.appVersion)+\(report.buildNumber)",
            "tags": [
                "platform": report.platform,
                "kind": report.kind,
                "os": report.osVersion,
                "device": report.deviceModel,
            ],
            "exception": [
                "values": [[
                    "type": report.exceptionType,
                    "value": TelemetryRedactor.redact("\(report.message)\n\(report.stackTrace)", maxLength: 8_000),
                ]],
            ],
            "breadcrumbs": ["values": crumbDicts],
        ]

        guard let hData = try? JSONSerialization.data(withJSONObject: envelopeHeader),
              let ihData = try? JSONSerialization.data(withJSONObject: itemHeader),
              let pData = try? JSONSerialization.data(withJSONObject: itemPayload),
              let hStr = String(data: hData, encoding: .utf8),
              let ihStr = String(data: ihData, encoding: .utf8),
              let pStr = String(data: pData, encoding: .utf8) else {
            return nil
        }
        return "\(hStr)\n\(ihStr)\n\(pStr)\n".data(using: .utf8)
    }
}

// MARK: - Local Crash Vault & Support Bundle Builder

public final class CrashVaultStore: @unchecked Sendable {
    public let directoryURL: URL
    private let maxStoredReports: Int
    private let maxBreadcrumbs: Int
    private let lock = NSLock()
    private var breadcrumbs: [TelemetryBreadcrumb] = []

    private var markerURL: URL { directoryURL.appendingPathComponent("session_active.marker") }
    private var crashesDirURL: URL { directoryURL.appendingPathComponent("crashes", isDirectory: true) }

    public init(directoryURL: URL, maxStoredReports: Int = 25, maxBreadcrumbs: Int = 50) {
        self.directoryURL = directoryURL
        self.maxStoredReports = maxStoredReports
        self.maxBreadcrumbs = maxBreadcrumbs
        try? FileManager.default.createDirectory(at: crashesDirURL, withIntermediateDirectories: true)
    }

    public func addBreadcrumb(category: String, message: String) {
        let entry = TelemetryBreadcrumb(
            timestampMs: Int64(Date().timeIntervalSince1970 * 1000),
            category: TelemetryRedactor.redact(category, maxLength: 40),
            message: TelemetryRedactor.redact(message, maxLength: 240)
        )
        lock.lock()
        defer { lock.unlock() }
        if breadcrumbs.count >= maxBreadcrumbs {
            breadcrumbs.removeFirst()
        }
        breadcrumbs.append(entry)
    }

    public func currentBreadcrumbs() -> [TelemetryBreadcrumb] {
        lock.lock()
        defer { lock.unlock() }
        return breadcrumbs
    }

    public func startSessionMarkerAndCheckUncleanExit(
        platform: String,
        appVersion: String,
        buildNumber: String,
        osVersion: String,
        deviceModel: String
    ) {
        lock.lock()
        let hadMarker = FileManager.default.fileExists(atPath: markerURL.path)
        let currentCrumbs = breadcrumbs
        try? FileManager.default.createDirectory(at: crashesDirURL, withIntermediateDirectories: true)
        try? "\(Int64(Date().timeIntervalSince1970 * 1000))".data(using: .utf8)?.write(to: markerURL)
        lock.unlock()

        if hadMarker {
            save(
                CrashReport(
                    kind: "unexpected_exit",
                    platform: platform,
                    appVersion: appVersion,
                    buildNumber: buildNumber,
                    osVersion: osVersion,
                    deviceModel: deviceModel,
                    exceptionType: "UnexpectedTermination",
                    message: "Previous session ended unexpectedly before clean backgrounding.",
                    stackTrace: "App process exited abnormally (memory termination, watchdog, or crash).",
                    breadcrumbs: currentCrumbs
                )
            )
        }
    }

    public func markCleanExitOrBackground() {
        lock.lock()
        try? FileManager.default.removeItem(at: markerURL)
        lock.unlock()
    }

    public func save(_ report: CrashReport) {
        lock.lock()
        defer { lock.unlock() }
        try? FileManager.default.createDirectory(at: crashesDirURL, withIntermediateDirectories: true)
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        if let data = try? encoder.encode(report) {
            let fileURL = crashesDirURL.appendingPathComponent("\(report.id).json")
            try? data.write(to: fileURL, options: .atomic)
        }
        pruneLocked()
    }

    public func listReports() -> [CrashReport] {
        lock.lock()
        defer { lock.unlock() }
        guard let urls = try? FileManager.default.contentsOfDirectory(
            at: crashesDirURL,
            includingPropertiesForKeys: [.contentModificationDateKey],
            options: .skipsHiddenFiles
        ) else {
            return []
        }
        let decoder = JSONDecoder()
        return urls
            .filter { $0.pathExtension == "json" }
            .compactMap { url -> CrashReport? in
                guard let data = try? Data(contentsOf: url) else { return nil }
                return try? decoder.decode(CrashReport.self, from: data)
            }
            .sorted { $0.timestampMs > $1.timestampMs }
    }

    public func clearReports() {
        lock.lock()
        defer { lock.unlock() }
        if let urls = try? FileManager.default.contentsOfDirectory(at: crashesDirURL, includingPropertiesForKeys: nil) {
            for u in urls {
                try? FileManager.default.removeItem(at: u)
            }
        }
    }

    public func markUploaded(id: String) {
        lock.lock()
        defer { lock.unlock() }
        let fileURL = crashesDirURL.appendingPathComponent("\(id).json")
        guard let data = try? Data(contentsOf: fileURL),
              var report = try? JSONDecoder().decode(CrashReport.self, from: data) else {
            return
        }
        report.uploaded = true
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        if let updated = try? encoder.encode(report) {
            try? updated.write(to: fileURL, options: .atomic)
        }
    }

    public func buildRedactedSupportBundle(
        config: AppConfig,
        unitPrefs: ResolvedUnitPrefs,
        appVersion: String,
        buildNumber: String,
        osVersion: String,
        deviceModel: String
    ) -> String {
        let bundle = RedactedSupportBundle(
            generatedAtIso: DomainFormatterCache.shared.formatISO8601(Date(), fractional: false),
            platform: "ios",
            appVersion: appVersion,
            buildNumber: buildNumber,
            osVersion: osVersion,
            deviceModel: deviceModel,
            uiMode: config.uiMode,
            authMode: config.authMode,
            haConfigured: config.hasHaUrl,
            unitSystemPref: config.unitSystemPref,
            resolvedFahrenheit: unitPrefs.isFahrenheit,
            resolvedImperialDistance: unitPrefs.isImperialDistance,
            use12HourClock: unitPrefs.use12HourClock,
            englishVariant: config.englishVariant,
            haCountry: unitPrefs.country,
            crashTelemetryOptIn: config.crashTelemetryEnabled,
            recentBreadcrumbs: Array(currentBreadcrumbs().suffix(25)),
            recentReports: Array(listReports().prefix(10))
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        guard let data = try? encoder.encode(bundle),
              let str = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return str
    }

    public func uploadPendingIfEnabled(
        http: HAHTTPTransport,
        config: AppConfig,
        appVersion: String
    ) async -> Int {
        guard config.crashTelemetryEnabled else { return 0 }
        let rawEndpoint = config.crashTelemetryEndpoint.trimmingCharacters(in: .whitespacesAndNewlines)
        guard rawEndpoint.lowercased().hasPrefix("https://") else { return 0 }
        let pending = listReports().filter { !$0.uploaded }
        guard !pending.isEmpty else { return 0 }

        let dsn = ParsedSentryDsn.parse(rawEndpoint)
        var sentCount = 0

        for report in pending.prefix(5) {
            let req: HAHTTPRequest
            if let dsn {
                guard let body = SentryEnvelopeBuilder.buildEnvelope(for: report) else { continue }
                req = HAHTTPRequest(
                    url: dsn.envelopeURL,
                    method: "POST",
                    headers: [
                        "Content-Type": "application/x-sentry-envelope",
                        "X-Sentry-Auth": dsn.authHeader(clientName: "house-console-ios/\(appVersion)"),
                    ],
                    body: body,
                    timeout: 10
                )
            } else {
                guard let url = URL(string: rawEndpoint),
                      let body = try? JSONEncoder().encode(report) else { continue }
                req = HAHTTPRequest(
                    url: url,
                    method: "POST",
                    headers: ["Content-Type": "application/json; charset=utf-8"],
                    body: body,
                    timeout: 10
                )
            }
            if let res = try? await http.send(req), res.isSuccessful {
                markUploaded(id: report.id)
                sentCount += 1
            }
        }
        return sentCount
    }

    private func pruneLocked() {
        guard let urls = try? FileManager.default.contentsOfDirectory(
            at: crashesDirURL,
            includingPropertiesForKeys: [.contentModificationDateKey],
            options: .skipsHiddenFiles
        ) else { return }
        let sorted = urls.filter { $0.pathExtension == "json" }.sorted { a, b in
            let da = (try? a.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            let db = (try? b.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            return da > db
        }
        if sorted.count > maxStoredReports {
            for old in sorted.dropFirst(maxStoredReports) {
                try? FileManager.default.removeItem(at: old)
            }
        }
    }
}

private struct RedactedSupportBundle: Codable {
    let generatedAtIso: String
    let platform: String
    let appVersion: String
    let buildNumber: String
    let osVersion: String
    let deviceModel: String
    let uiMode: String
    let authMode: String
    let haConfigured: Bool
    let unitSystemPref: String
    let resolvedFahrenheit: Bool
    let resolvedImperialDistance: Bool
    let use12HourClock: Bool
    let englishVariant: String
    let haCountry: String
    let crashTelemetryOptIn: Bool
    let recentBreadcrumbs: [TelemetryBreadcrumb]
    let recentReports: [CrashReport]
}
