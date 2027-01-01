import Foundation

/// Cross-platform WAN probe hysteresis, voice follow-up window, and provider waterfall routing rules
/// matching Android `:core-ha` `CoreVoiceAndProviderPolicy`.
public enum CoreVoiceAndProviderPolicy {
    public static let defaultFollowUpSec: Int = 8
    public static let followUpDurationsSec: [Int] = [0, 5, 8, 12]
    public static let routingAuto = "auto"

    public enum WanState: String, Codable, Equatable, Sendable {
        case unknown
        case online
        case offline
    }

    public struct WanSnapshot: Codable, Equatable, Sendable {
        public var state: WanState
        public var consecutiveFailures: Int
        public var consecutiveSuccesses: Int
        public var checkedAtMs: Int64

        public init(
            state: WanState = .unknown,
            consecutiveFailures: Int = 0,
            consecutiveSuccesses: Int = 0,
            checkedAtMs: Int64 = 0
        ) {
            self.state = state
            self.consecutiveFailures = consecutiveFailures
            self.consecutiveSuccesses = consecutiveSuccesses
            self.checkedAtMs = checkedAtMs
        }
    }

    public struct WaterfallPlan: Equatable, Sendable {
        public var firstChoice: String?
        public var candidates: [String]
        public var isAutoMode: Bool
    }

    private static let closingPhrases: Set<String> = [
        "thanks", "thank you", "thank you very much", "done", "that's all",
        "thats all", "all good", "never mind", "nevermind", "stop", "cancel",
        "no thanks", "nothing else",
    ]

    public static func evaluateWanProbe(
        prev: WanSnapshot,
        probeResults: [Bool],
        nowMs: Int64,
        failureThreshold: Int = 2,
        recoveryThreshold: Int = 1,
        osNetworkValidated: Bool = false
    ) -> WanSnapshot {
        let onlineNow = probeResults.contains(true)
        let failures = onlineNow ? 0 : prev.consecutiveFailures + 1
        let successes = onlineNow ? prev.consecutiveSuccesses + 1 : 0
        let next: WanState
        switch prev.state {
        case .unknown:
            if onlineNow {
                next = .online
            } else if !osNetworkValidated && failures >= max(1, failureThreshold) {
                next = .offline
            } else if osNetworkValidated {
                next = .online
            } else {
                next = .unknown
            }
        case .online:
            next = failures >= max(1, failureThreshold) ? .offline : .online
        case .offline:
            next = successes >= max(1, recoveryThreshold) ? .online : .offline
        }
        return WanSnapshot(state: next, consecutiveFailures: failures, consecutiveSuccesses: successes, checkedAtMs: nowMs)
    }

    public static func isHaConnectedLocally(
        activeBaseUrl: String,
        isLocalUrl: (String) -> Bool,
        isOnLocalTransport: Bool = true
    ) -> Bool {
        let clean = activeBaseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        return clean.isEmpty ? isOnLocalTransport : isLocalUrl(clean)
    }

    public static func reconcileWanState(
        probedState: WanState,
        haOnline: Bool,
        haConnectedLocally: Bool,
        osNetworkValidated: Bool = false
    ) -> WanState {
        if haOnline && !haConnectedLocally { return .online }
        if !haConnectedLocally && osNetworkValidated && probedState == .offline { return .online }
        return probedState
    }

    public static func formatLinkBanner(
        haOnline: Bool,
        haConnecting: Bool,
        wanState: WanState,
        wanMonitorEnabled: Bool,
        dataAsOfClock: String,
        haConnectedLocally: Bool = true
    ) -> (text: String, isWarning: Bool)? {
        let remoteHaProvesInternet = haOnline && !haConnectedLocally
        let wanDown = wanMonitorEnabled && wanState == .offline && !remoteHaProvesInternet
        if !haOnline {
            let base = haConnecting ? "Reconnecting · data as of \(dataAsOfClock)" : "Offline · data as of \(dataAsOfClock)"
            return (wanDown ? "\(base) · No Internet" : base, true)
        }
        if wanDown {
            return ("Home Assistant Local OK · Internet Offline", false)
        }
        return nil
    }

    public static func planProviderWaterfall(
        routingMode: String,
        priorityOrder: [String],
        eligibleProviders: Set<String>,
        defaultOrder: [String]
    ) -> WaterfallPlan {
        let cleanMode = routingMode.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        var ordered: [String] = []
        for p in (priorityOrder + defaultOrder) {
            let c = p.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if !c.isEmpty && !ordered.contains(c) { ordered.append(c) }
        }
        if !cleanMode.isEmpty && cleanMode != routingAuto {
            return WaterfallPlan(
                firstChoice: cleanMode,
                candidates: eligibleProviders.contains(cleanMode) ? [cleanMode] : [],
                isAutoMode: false
            )
        }
        let filtered = ordered.filter { eligibleProviders.contains($0) }
        return WaterfallPlan(firstChoice: filtered.first, candidates: filtered, isAutoMode: true)
    }

    public static func isClosingPhrase(_ spoken: String) -> Bool {
        let stripped = spoken.lowercased()
            .components(separatedBy: CharacterSet(charactersIn: ".!?,;:'\""))
            .joined()
            .split(whereSeparator: { $0.isWhitespace })
            .joined(separator: " ")
        return !stripped.isEmpty && closingPhrases.contains(stripped)
    }
}
