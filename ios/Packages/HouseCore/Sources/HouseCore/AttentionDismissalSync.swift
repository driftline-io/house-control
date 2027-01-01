import Foundation

/// Shared household-wide tab attention dismissal protocol and matching logic matching
/// Android `:core-ha` `CoreAttentionDismissalSync`.
public enum AttentionDismissalSync {
    public static let cmdDismissAttention = "house_control/dismiss_attention"
    public static let ttlDefaultMs: Int64 = 12 * 3_600_000
    public static let ttlReminderMs: Int64 = 24 * 3_600_000
    public static let clockSkewToleranceMs: Int64 = 2_000

    public struct Entry: Codable, Equatable, Hashable, Sendable {
        public var id: String
        public var dismissedAtMs: Int64
        public var dismissedBy: String
        public var entityChangedMs: Int64

        public init(
            id: String = "",
            dismissedAtMs: Int64 = 0,
            dismissedBy: String = "",
            entityChangedMs: Int64 = 0
        ) {
            self.id = id
            self.dismissedAtMs = dismissedAtMs
            self.dismissedBy = dismissedBy
            self.entityChangedMs = entityChangedMs
        }
    }

    /// Device-local connectivity notices (`wan:offline`) stay local; all other alerts sync across the home.
    public static func isHouseholdSyncable(_ attentionId: String) -> Bool {
        !attentionId.isEmpty && attentionId != "wan:offline"
    }

    public static func dismissAttentionPayload(
        attentionId: String,
        actor: String,
        entityChangedMs: Int64 = 0,
        undismiss: Bool = false
    ) -> JSONObject {
        var obj: JSONObject = [
            "attention_id": .string(attentionId),
            "actor": .string(actor),
        ]
        if entityChangedMs > 0 { obj["entity_changed_ms"] = .int(entityChangedMs) }
        if undismiss { obj["undismiss"] = .bool(true) }
        return obj
    }

    public static func parseMap(_ obj: JSONObject?) -> [String: Entry] {
        guard let obj else { return [:] }
        var out: [String: Entry] = [:]
        for (k, v) in obj {
            guard let item = v.objectValue else { continue }
            let id = (item.str("id").flatMap { $0.isEmpty ? nil : $0 }) ?? k
            out[id] = Entry(
                id: id,
                dismissedAtMs: item.int64("dismissed_at_ms") ?? 0,
                dismissedBy: item.str("dismissed_by") ?? "",
                entityChangedMs: item.int64("entity_changed_ms") ?? 0
            )
        }
        return out
    }

    /// Returns true when `id` should stay hidden on this device because it was dismissed locally
    /// or by another device in the same household for the current occurrence/cycle.
    public static func isDismissed(
        id: String,
        occurredAtMs: Int64,
        stickyUntilResolved: Bool,
        localDismissedIds: Set<String>,
        householdDismissals: [String: Entry],
        nowMs: Int64
    ) -> Bool {
        if stickyUntilResolved { return false }
        if localDismissedIds.contains(id) { return true }
        guard isHouseholdSyncable(id), let rec = householdDismissals[id], rec.dismissedAtMs > 0 else {
            return false
        }
        if occurredAtMs > 0 {
            return (rec.entityChangedMs > 0 && occurredAtMs <= rec.entityChangedMs + clockSkewToleranceMs)
                || (rec.dismissedAtMs + clockSkewToleranceMs >= occurredAtMs)
        }
        let ttl = id.hasPrefix("car_rem:") ? ttlReminderMs : ttlDefaultMs
        return nowMs - rec.dismissedAtMs < ttl
    }
}
