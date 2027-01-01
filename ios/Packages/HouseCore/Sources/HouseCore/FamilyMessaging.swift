import Foundation

/// One family direct or group message synced across Android and iOS House Console devices
/// via Home Assistant (`house-console-family-chat` hidden Lovelace storage) and delivered
/// via Home Assistant `notify.mobile_app_*` push notifications.
public struct FamilyMessage: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var ts: Int64
    public var senderPersonId: String
    public var senderName: String
    public var senderDeviceId: String
    public var recipientPersonId: String
    public var recipientName: String
    public var text: String
    public var pushSent: Bool
    public var deliveryNote: String
    public var audioMediaId: String
    public var audioBase64: String
    public var audioDurationSec: Int
    public var audioWaveform: [Int]

    public var isVoiceNote: Bool {
        !audioMediaId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            || !audioBase64.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    public var threadKey: String {
        FamilyMessaging.threadKey(senderPersonId, recipientPersonId)
    }

    public init(
        id: String,
        ts: Int64,
        senderPersonId: String,
        senderName: String,
        senderDeviceId: String = "",
        recipientPersonId: String,
        recipientName: String = "",
        text: String,
        pushSent: Bool = false,
        deliveryNote: String = "",
        audioMediaId: String = "",
        audioBase64: String = "",
        audioDurationSec: Int = 0,
        audioWaveform: [Int] = []
    ) {
        self.id = id
        self.ts = ts
        self.senderPersonId = senderPersonId
        self.senderName = senderName
        self.senderDeviceId = senderDeviceId
        self.recipientPersonId = recipientPersonId
        self.recipientName = recipientName
        self.text = text
        self.pushSent = pushSent
        self.deliveryNote = deliveryNote
        self.audioMediaId = audioMediaId
        self.audioBase64 = audioBase64
        self.audioDurationSec = audioDurationSec
        self.audioWaveform = audioWaveform
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        ts = try c.decode(Int64.self, forKey: .ts)
        senderPersonId = try c.decode(String.self, forKey: .senderPersonId)
        senderName = try c.decode(String.self, forKey: .senderName)
        senderDeviceId = try c.decodeIfPresent(String.self, forKey: .senderDeviceId) ?? ""
        recipientPersonId = try c.decode(String.self, forKey: .recipientPersonId)
        recipientName = try c.decodeIfPresent(String.self, forKey: .recipientName) ?? ""
        text = try c.decode(String.self, forKey: .text)
        pushSent = try c.decodeIfPresent(Bool.self, forKey: .pushSent) ?? false
        deliveryNote = try c.decodeIfPresent(String.self, forKey: .deliveryNote) ?? ""
        audioMediaId = try c.decodeIfPresent(String.self, forKey: .audioMediaId) ?? ""
        audioBase64 = try c.decodeIfPresent(String.self, forKey: .audioBase64) ?? ""
        audioDurationSec = try c.decodeIfPresent(Int.self, forKey: .audioDurationSec) ?? 0
        audioWaveform = try c.decodeIfPresent([Int].self, forKey: .audioWaveform) ?? []
    }
}

public struct FamilyChatDocument: Codable, Equatable, Sendable {
    public var version: Int
    public var updatedAt: Int64
    public var messages: [FamilyMessage]

    public init(version: Int = 1, updatedAt: Int64 = 0, messages: [FamilyMessage] = []) {
        self.version = version
        self.updatedAt = updatedAt
        self.messages = messages
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decodeIfPresent(Int.self, forKey: .version) ?? 1
        updatedAt = try c.decodeIfPresent(Int64.self, forKey: .updatedAt) ?? 0
        messages = try c.decodeIfPresent([FamilyMessage].self, forKey: .messages) ?? []
    }
}

public enum FamilyMessaging {
    public static let familyGroupId = "family"
    public static let homeId = "home"
    public static let haStorageUrlPath = "house-console-family-chat"
    public static let haDocKey = "house_console_family_chat"
    public static let relayNotifPrefix = "hc_fmsg_"
    public static let maxMessages = 250
    public static let maxTextLength = 500
    public static let maxInlineAudioBytes = 48_000

    public static func voiceNoteSummaryText(durationSec: Int) -> String {
        let s = max(1, durationSec)
        return String(format: "Voice message (%d:%02d)", s / 60, s % 60)
    }

    public static func threadKey(_ a: String, _ b: String) -> String {
        let x = a.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let y = b.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if x == familyGroupId || y == familyGroupId { return familyGroupId }
        return x <= y ? "dm:\(x)|\(y)" : "dm:\(y)|\(x)"
    }

    public static func peerId(for msg: FamilyMessage, selfId: String) -> String {
        if msg.recipientPersonId.caseInsensitiveCompare(familyGroupId) == .orderedSame {
            return familyGroupId
        }
        return msg.senderPersonId.caseInsensitiveCompare(selfId) == .orderedSame
            ? msg.recipientPersonId
            : msg.senderPersonId
    }

    public static func messagesForThread(_ messages: [FamilyMessage], selfId: String, peerId: String) -> [FamilyMessage] {
        let key = threadKey(selfId, peerId)
        return messages
            .filter { $0.threadKey == key }
            .sorted { $0.ts < $1.ts }
    }

    public static func isAddressedToDevice(
        _ msg: FamilyMessage,
        selfId: String,
        thisDeviceId: String,
        isTabletMode: Bool
    ) -> Bool {
        if !thisDeviceId.isEmpty && msg.senderDeviceId == thisDeviceId { return false }
        if msg.senderPersonId.caseInsensitiveCompare(selfId) == .orderedSame && !isTabletMode { return false }
        if msg.recipientPersonId.caseInsensitiveCompare(familyGroupId) == .orderedSame { return true }
        if msg.recipientPersonId.caseInsensitiveCompare(selfId) == .orderedSame { return true }
        if msg.recipientPersonId.caseInsensitiveCompare(homeId) == .orderedSame && isTabletMode { return true }
        return false
    }

    public static func unreadCount(
        in messages: [FamilyMessage],
        selfId: String,
        peerId: String,
        lastReadMs: Int64,
        thisDeviceId: String,
        isTabletMode: Bool
    ) -> Int {
        let key = threadKey(selfId, peerId)
        return messages.filter { msg in
            msg.threadKey == key
                && msg.ts > lastReadMs
                && isAddressedToDevice(msg, selfId: selfId, thisDeviceId: thisDeviceId, isTabletMode: isTabletMode)
        }.count
    }

    public static func totalUnreadCount(
        in messages: [FamilyMessage],
        selfId: String,
        lastReadByThread: [String: Int64],
        thisDeviceId: String,
        isTabletMode: Bool
    ) -> Int {
        messages.filter { msg in
            guard isAddressedToDevice(msg, selfId: selfId, thisDeviceId: thisDeviceId, isTabletMode: isTabletMode) else {
                return false
            }
            let readAt = lastReadByThread[msg.threadKey] ?? 0
            return msg.ts > readAt
        }.count
    }

    public static func latestUnreadMessage(
        in messages: [FamilyMessage],
        selfId: String,
        lastReadByThread: [String: Int64],
        thisDeviceId: String,
        isTabletMode: Bool
    ) -> FamilyMessage? {
        messages
            .filter { msg in
                isAddressedToDevice(msg, selfId: selfId, thisDeviceId: thisDeviceId, isTabletMode: isTabletMode)
                    && msg.ts > (lastReadByThread[msg.threadKey] ?? 0)
            }
            .max(by: { $0.ts < $1.ts })
    }

    public static func mergeMessages(
        local: [FamilyMessage],
        remote: [FamilyMessage],
        maxKeep: Int = maxMessages
    ) -> [FamilyMessage] {
        var byId: [String: FamilyMessage] = [:]
        func offer(_ m: FamilyMessage) {
            guard !m.id.isEmpty, (!m.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || m.isVoiceNote) else { return }
            if let cur = byId[m.id] {
                let upgradedMedia = cur.audioMediaId.isEmpty && !m.audioMediaId.isEmpty
                let upgradedPush = !cur.pushSent && m.pushSent && (!m.audioMediaId.isEmpty || cur.audioMediaId.isEmpty)
                if upgradedMedia || upgradedPush {
                    byId[m.id] = m
                }
            } else {
                byId[m.id] = m
            }
        }
        remote.forEach(offer)
        local.forEach(offer)
        let sorted = byId.values.sorted { $0.ts < $1.ts }
        return sorted.count > maxKeep ? Array(sorted.suffix(maxKeep)) : sorted
    }

    public static func buildLovelaceDoc(
        messages: [FamilyMessage],
        updatedAt: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> JSONObject {
        let trimmed = messages
            .sorted { $0.ts < $1.ts }
            .suffix(maxMessages)
            .map { m -> FamilyMessage in
                var copy = m
                let clean = String(m.text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(maxTextLength))
                copy.text = clean.isEmpty && m.isVoiceNote ? voiceNoteSummaryText(durationSec: m.audioDurationSec) : clean
                copy.audioWaveform = Array(m.audioWaveform.prefix(24)).map { min(max($0, 0), 100) }
                if !m.audioMediaId.isEmpty { copy.audioBase64 = "" }
                return copy
            }
        let doc = FamilyChatDocument(version: 1, updatedAt: updatedAt, messages: Array(trimmed))
        let encoded: JSONValue = {
            guard let data = try? JSONEncoder().encode(doc),
                  let val = try? JSONDecoder().decode(JSONValue.self, from: data) else {
                return .object([:])
            }
            return val
        }()
        return [
            "title": .string("House Console Family Chat"),
            "views": .array([]),
            haDocKey: encoded,
        ]
    }

    public static func parseFromLovelaceDoc(_ doc: JSONObject) -> [FamilyMessage] {
        guard let raw = doc[haDocKey] else { return [] }
        let data: Data?
        switch raw {
        case .object:
            data = try? JSONEncoder().encode(raw)
        case .string(let s) where !s.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty:
            data = s.data(using: .utf8)
        default:
            data = nil
        }
        guard let data,
              let parsed = try? JSONDecoder().decode(FamilyChatDocument.self, from: data) else {
            return []
        }
        return parsed.messages.sorted { $0.ts < $1.ts }
    }

    public static func encodeRelayEnvelope(_ msg: FamilyMessage) -> String {
        guard let data = try? JSONEncoder().encode(msg),
              let str = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return str
    }

    public static func parseRelayEnvelope(notificationId: String, body: String) -> FamilyMessage? {
        guard notificationId.hasPrefix(relayNotifPrefix),
              let data = body.trimmingCharacters(in: .whitespacesAndNewlines).data(using: .utf8) else {
            return nil
        }
        return try? JSONDecoder().decode(FamilyMessage.self, from: data)
    }

    public static func resolveNotifyServices(
        recipientPersonId: String,
        senderPersonId: String,
        entities: [String: Entity],
        availableNotifyServices: Set<String> = []
    ) -> [String] {
        let target = recipientPersonId.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if target.isEmpty || target == homeId { return [] }

        let allPeople = EntityResolver.people(entities: entities)
        if target == familyGroupId {
            var out: [String] = []
            for p in allPeople where p.id.caseInsensitiveCompare(senderPersonId) != .orderedSame {
                for svc in resolveForPerson(p, allPeople: allPeople, entities: entities, available: availableNotifyServices) where !out.contains(svc) {
                    out.append(svc)
                }
            }
            return out
        }

        guard let person = entities[recipientPersonId]
            ?? allPeople.first(where: { $0.id.caseInsensitiveCompare(recipientPersonId) == .orderedSame }) else {
            return []
        }
        return resolveForPerson(person, allPeople: allPeople, entities: entities, available: availableNotifyServices)
    }

    private static func resolveForPerson(
        _ person: Entity,
        allPeople: [Entity],
        entities: [String: Entity],
        available: Set<String>
    ) -> [String] {
        var trackers: [String] = []
        for t in person.strings("device_trackers") where t.hasPrefix("device_tracker.") && !trackers.contains(t) {
            trackers.append(t)
        }
        if let src = person.str("source"), src.hasPrefix("device_tracker."), !trackers.contains(src) {
            trackers.append(src)
        }
        let mobileAvail = available.filter { $0.hasPrefix("mobile_app_") }.sorted()

        if !mobileAvail.isEmpty {
            var exact: [String] = []
            for tid in trackers {
                let slug = String(tid.dropFirst("device_tracker.".count))
                let cand = "mobile_app_\(slug)"
                if let hit = mobileAvail.first(where: { $0.caseInsensitiveCompare(cand) == .orderedSame }), !exact.contains(hit) {
                    exact.append(hit)
                }
            }
            if !exact.isEmpty { return exact }

            var otherOwned = Set<String>()
            for other in allPeople where other.id.caseInsensitiveCompare(person.id) != .orderedSame {
                for t in other.strings("device_trackers") where t.hasPrefix("device_tracker.") {
                    otherOwned.insert("mobile_app_\(t.dropFirst("device_tracker.".count))".lowercased())
                }
                if let src = other.str("source"), src.hasPrefix("device_tracker.") {
                    otherOwned.insert("mobile_app_\(src.dropFirst("device_tracker.".count))".lowercased())
                }
            }

            let sep = CharacterSet(charactersIn: " _-")
            var personTokens = Set<String>()
            let slug = String(person.id.dropFirst("person.".count)).lowercased()
            for tok in slug.components(separatedBy: sep) where tok.count >= 3 { personTokens.insert(tok) }
            for tok in person.name.lowercased().components(separatedBy: sep) where tok.count >= 3 { personTokens.insert(tok) }

            if !personTokens.isEmpty {
                let fuzzy = mobileAvail.filter { svc in
                    let low = svc.lowercased()
                    if otherOwned.contains(low) { return false }
                    let svcTokens = Set(String(low.dropFirst("mobile_app_".count)).components(separatedBy: sep).filter { !$0.isEmpty })
                    return personTokens.contains { tok in
                        svcTokens.contains(tok) || svcTokens.contains { $0.hasPrefix(tok) && $0.count <= tok.count + 2 }
                    }
                }
                if !fuzzy.isEmpty { return fuzzy }
            }
            return []
        }

        var fallback: [String] = []
        for tid in trackers {
            let tr = entities[tid]
            let srcType = tr?.str("source_type")
            if tr == nil || srcType == nil || srcType == "gps" {
                let svc = "mobile_app_\(tid.dropFirst("device_tracker.".count))"
                if !fallback.contains(svc) { fallback.append(svc) }
            }
        }
        return fallback
    }

    public static func quickMessages(for peerId: String, isAway: Bool) -> [String] {
        if peerId == familyGroupId {
            return ["Dinner's ready!", "Heading home now", "Anyone need anything?", "Leaving in 10 mins"]
        }
        if peerId == homeId {
            return ["I'm 5 mins away", "Dinner's ready!", "Can someone open the garage?", "Just got here"]
        }
        if isAway {
            return ["What's your ETA?", "Heading home soon?", "Need anything picked up?", "Call me when you're free"]
        }
        return ["Dinner's ready!", "Come downstairs", "Need a hand?", "On my way"]
    }

    public static let quickReplies: [String] = ["Got it 👍", "On my way", "Call you soon"]
}
