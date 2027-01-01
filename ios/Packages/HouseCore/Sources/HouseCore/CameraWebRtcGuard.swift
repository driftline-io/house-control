import Foundation

/// Thread-safe Nest/HA WebRTC offer burst guard and HTTP 429 circuit breaker matching Android
/// `:core-ha` `CoreCameraWebRtcGuard`.
public final class CoreCameraWebRtcGuard: @unchecked Sendable {
    public struct OfferDecision: Equatable, Sendable {
        public let allowed: Bool
        public let reason: String?
        public let retryAfterMs: Int64
        public let isRateLimit: Bool

        public init(allowed: Bool, reason: String? = nil, retryAfterMs: Int64 = 0, isRateLimit: Bool = false) {
            self.allowed = allowed
            self.reason = reason
            self.retryAfterMs = retryAfterMs
            self.isRateLimit = isRateLimit
        }
    }

    private let lock = NSLock()
    private let minEntityIntervalMs: Int64
    private let burstWindowMs: Int64
    private let maxOffersPerBurst: Int
    private let rollingWindowMs: Int64
    private let maxOffersPerMinute: Int
    private let rateLimitStepsMs: [Int64]

    private var inFlight: Set<String> = []
    private var lastEntityOfferMs: [String: Int64] = [:]
    private var offerTimestamps: [Int64] = []
    private var consecutiveRateLimits: Int = 0
    private var rateLimitUntilMs: Int64 = 0

    public init(
        minEntityIntervalMs: Int64 = 2_500,
        burstWindowMs: Int64 = 10_000,
        maxOffersPerBurst: Int = 4,
        rollingWindowMs: Int64 = 60_000,
        maxOffersPerMinute: Int = 8,
        rateLimitStepsMs: [Int64] = [20_000, 45_000, 90_000]
    ) {
        self.minEntityIntervalMs = minEntityIntervalMs
        self.burstWindowMs = burstWindowMs
        self.maxOffersPerBurst = maxOffersPerBurst
        self.rollingWindowMs = rollingWindowMs
        self.maxOffersPerMinute = maxOffersPerMinute
        self.rateLimitStepsMs = rateLimitStepsMs.isEmpty ? [20_000] : rateLimitStepsMs
    }

    public static func isRateLimitError(_ raw: String?) -> Bool {
        let msg = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !msg.isEmpty else { return false }
        return msg.contains("429")
            || msg.contains("resource_exhausted")
            || msg.contains("too many requests")
            || msg.contains("rate limit")
            || msg.contains("rate_limit")
            || msg.contains("quota")
            || msg.contains("throttl")
    }

    public func tryAcquireOffer(entityId: String, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> OfferDecision {
        lock.lock(); defer { lock.unlock() }
        if nowMs < rateLimitUntilMs {
            let remaining = rateLimitUntilMs - nowMs
            let secs = max(1, Int(ceil(Double(remaining) / 1000.0)))
            return OfferDecision(allowed: false, reason: "rate_limit_429:\(secs)s", retryAfterMs: remaining, isRateLimit: true)
        }
        if inFlight.contains(entityId) {
            return OfferDecision(allowed: false, reason: "offer_in_flight", retryAfterMs: 1_500)
        }
        if let prev = lastEntityOfferMs[entityId], nowMs - prev < minEntityIntervalMs {
            return OfferDecision(allowed: false, reason: "burst_guard", retryAfterMs: max(250, minEntityIntervalMs - (nowMs - prev)))
        }
        offerTimestamps.removeAll { nowMs - $0 >= rollingWindowMs }
        let burst = offerTimestamps.filter { nowMs - $0 < burstWindowMs }
        if burst.count >= maxOffersPerBurst, let oldest = burst.first {
            return OfferDecision(allowed: false, reason: "burst_guard", retryAfterMs: max(250, burstWindowMs - (nowMs - oldest)))
        }
        if offerTimestamps.count >= maxOffersPerMinute, let oldest = offerTimestamps.first {
            return OfferDecision(allowed: false, reason: "burst_guard", retryAfterMs: max(500, rollingWindowMs - (nowMs - oldest)))
        }
        inFlight.insert(entityId)
        lastEntityOfferMs[entityId] = nowMs
        offerTimestamps.append(nowMs)
        return OfferDecision(allowed: true)
    }

    public func recordOfferFinished(
        entityId: String,
        succeeded: Bool,
        errorMessage: String? = nil,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) {
        lock.lock(); defer { lock.unlock() }
        inFlight.remove(entityId)
        if succeeded {
            consecutiveRateLimits = 0
            rateLimitUntilMs = 0
        } else if Self.isRateLimitError(errorMessage) {
            consecutiveRateLimits += 1
            let idx = min(max(0, consecutiveRateLimits - 1), rateLimitStepsMs.count - 1)
            rateLimitUntilMs = max(rateLimitUntilMs, nowMs + max(1_000, rateLimitStepsMs[idx]))
        }
    }

    public func releaseInFlight(entityId: String) {
        lock.lock(); defer { lock.unlock() }
        inFlight.remove(entityId)
    }

    public func rateLimitRemainingMs(nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Int64 {
        lock.lock(); defer { lock.unlock() }
        return max(0, rateLimitUntilMs - nowMs)
    }

    public func reset() {
        lock.lock(); defer { lock.unlock() }
        inFlight.removeAll()
        lastEntityOfferMs.removeAll()
        offerTimestamps.removeAll()
        consecutiveRateLimits = 0
        rateLimitUntilMs = 0
    }
}
