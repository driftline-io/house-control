import Foundation

/// Pure read-only Entity Health & Setup Doctor shared contract for HouseCore (iOS/macOS) & Android.
public enum EntityDoctorIssueKind: String, Codable, Sendable {
    case missing
    case unavailable
    case unassignedArea = "unassigned_area"
}

public struct EntityDoctorEntitySnapshot: Sendable {
    public let id: String
    public let name: String
    public let domain: String
    public let state: String
    public let lastChangedEpochSec: Double
    public let areaId: String?

    public init(id: String, name: String, domain: String, state: String, lastChangedEpochSec: Double, areaId: String? = nil) {
        self.id = id
        self.name = name
        self.domain = domain
        self.state = state
        self.lastChangedEpochSec = lastChangedEpochSec
        self.areaId = areaId
    }
}

public struct EntityDoctorRefSpec: Sendable {
    public let slotKey: String
    public let slotLabel: String
    public let category: String
    public let entityId: String
    public let allowedDomains: Set<String>

    public init(slotKey: String, slotLabel: String, category: String, entityId: String, allowedDomains: Set<String> = []) {
        self.slotKey = slotKey
        self.slotLabel = slotLabel
        self.category = category
        self.entityId = entityId
        self.allowedDomains = allowedDomains
    }
}

public struct EntityDoctorPatch: Identifiable, Sendable {
    public var id: String { "\(slotKey)|\(fromEntityId)->\(toEntityId)" }
    public let slotKey: String
    public let slotLabel: String
    public let fromEntityId: String
    public let toEntityId: String
    public let candidateName: String
    public let reason: String

    public init(slotKey: String, slotLabel: String, fromEntityId: String, toEntityId: String, candidateName: String, reason: String) {
        self.slotKey = slotKey
        self.slotLabel = slotLabel
        self.fromEntityId = fromEntityId
        self.toEntityId = toEntityId
        self.candidateName = candidateName
        self.reason = reason
    }
}

public struct EntityDoctorIssue: Identifiable, Sendable {
    public let id: String
    public let kind: EntityDoctorIssueKind
    public let entityId: String
    public let friendlyName: String
    public let category: String
    public let detail: String
    public let patch: EntityDoctorPatch?
}

public struct EntityHealthDoctorReport: Sendable {
    public let scannedRefs: Int
    public let missingIssues: [EntityDoctorIssue]
    public let unavailableIssues: [EntityDoctorIssue]
    public let unassignedAreaIssues: [EntityDoctorIssue]
    public let suggestedPatches: [EntityDoctorPatch]
    public let generatedAtMs: Int64

    public var totalIssues: Int {
        missingIssues.count + unavailableIssues.count + unassignedAreaIssues.count
    }
}

public enum EntityHealthDoctor {
    private static let controllableDomains: Set<String> = [
        "light", "switch", "climate", "cover", "lock", "fan", "media_player", "vacuum", "camera"
    ]

    public static func redactText(_ raw: String) -> String {
        var clean = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.isEmpty { return "" }
        clean = clean.replacingOccurrences(of: #"https?://\S+"#, with: "[redacted-url]", options: [.regularExpression, .caseInsensitive])
        clean = clean.replacingOccurrences(of: #"\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+|\bBearer\s+\S+"#, with: "[redacted]", options: [.regularExpression, .caseInsensitive])
        clean = clean.replacingOccurrences(of: #"(token|password|secret|api_key|authsig)=[^\s&]+"#, with: "$1=[redacted]", options: [.regularExpression, .caseInsensitive])
        return String(clean.prefix(180))
    }

    public static func scan(
        refs: [EntityDoctorRefSpec],
        entities: [String: EntityDoctorEntitySnapshot],
        nowMs: Int64,
        staleUnavailableSec: Double = 86_400,
        includeUnassignedAreas: Bool = true
    ) -> EntityHealthDoctorReport {
        let nowSec = Double(nowMs) / 1000.0
        var missing: [EntityDoctorIssue] = []
        var unavailable: [EntityDoctorIssue] = []
        var patches: [EntityDoctorPatch] = []
        var seenMissing: Set<String> = []
        var seenUnavailable: Set<String> = []
        var scannedCount = 0

        for ref in refs {
            let eid = ref.entityId.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !eid.isEmpty else { continue }
            scannedCount += 1

            if let live = entities[eid] {
                let st = live.state.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                if (st == "unavailable" || st == "unknown"), seenUnavailable.insert(eid).inserted {
                    let age = live.lastChangedEpochSec > 0 ? max(0, nowSec - live.lastChangedEpochSec) : staleUnavailableSec
                    if age >= staleUnavailableSec {
                        let hrs = max(24, Int(age / 3600.0))
                        unavailable.append(
                            EntityDoctorIssue(
                                id: "unavail:\(eid)",
                                kind: .unavailable,
                                entityId: redactText(eid),
                                friendlyName: redactText(live.name.isEmpty ? eid : live.name),
                                category: ref.category,
                                detail: "\(redactText(ref.slotLabel)) · unavailable ~\(hrs)h",
                                patch: nil
                            )
                        )
                    }
                }
            } else {
                let dedupe = "\(ref.slotKey)|\(eid)"
                guard seenMissing.insert(dedupe).inserted else { continue }
                let patch = findUnambiguousCandidate(ref: ref, missingId: eid, entities: entities)
                if let patch { patches.append(patch) }
                let safeId = redactText(eid)
                missing.append(
                    EntityDoctorIssue(
                        id: "missing:\(dedupe)",
                        kind: .missing,
                        entityId: safeId,
                        friendlyName: redactText(ref.slotLabel),
                        category: ref.category,
                        detail: patch.map { "Missing from HA · match found: \(redactText($0.toEntityId))" }
                            ?? "Entity \(safeId) was not found in Home Assistant",
                        patch: patch
                    )
                )
            }
        }

        let unassigned: [EntityDoctorIssue]
        if includeUnassignedAreas {
            unassigned = entities.values
                .filter { e in
                    let st = e.state.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                    return controllableDomains.contains(e.domain)
                        && st != "unavailable" && st != "unknown"
                        && (e.areaId ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                }
                .sorted { $0.name.lowercased() < $1.name.lowercased() }
                .prefix(24)
                .map { e in
                    EntityDoctorIssue(
                        id: "area:\(e.id)",
                        kind: .unassignedArea,
                        entityId: redactText(e.id),
                        friendlyName: redactText(e.name.isEmpty ? e.id : e.name),
                        category: "Rooms & Areas",
                        detail: "No Home Assistant area assigned (\(e.domain))",
                        patch: nil
                    )
                }
        } else {
            unassigned = []
        }

        return EntityHealthDoctorReport(
            scannedRefs: scannedCount,
            missingIssues: missing,
            unavailableIssues: unavailable,
            unassignedAreaIssues: unassigned,
            suggestedPatches: patches,
            generatedAtMs: nowMs
        )
    }

    private static func stripNumericSuffix(_ raw: String) -> String {
        raw.replacingOccurrences(of: #"_[0-9]+$"#, with: "", options: .regularExpression)
    }

    private static func findUnambiguousCandidate(
        ref: EntityDoctorRefSpec,
        missingId: String,
        entities: [String: EntityDoctorEntitySnapshot]
    ) -> EntityDoctorPatch? {
        guard let dot = missingId.firstIndex(of: ".") else { return nil }
        let domain = String(missingId[..<dot])
        let rawObj = String(missingId[missingId.index(after: dot)...]).lowercased()
        let baseSlug = stripNumericSuffix(rawObj)
        guard !domain.isEmpty, baseSlug.count >= 3 else { return nil }
        let allowed = ref.allowedDomains.isEmpty ? [domain] : ref.allowedDomains

        let pool = entities.values.filter { cand in
            let st = cand.state.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            return cand.id != missingId && allowed.contains(cand.domain) && st != "unavailable" && st != "unknown"
        }

        let slugMatches = pool.filter { cand in
            guard cand.domain == domain, let cDot = cand.id.firstIndex(of: ".") else { return false }
            let obj = String(cand.id[cand.id.index(after: cDot)...]).lowercased()
            return stripNumericSuffix(obj) == baseSlug
        }
        if slugMatches.count == 1, let m = slugMatches.first {
            return EntityDoctorPatch(
                slotKey: ref.slotKey,
                slotLabel: redactText(ref.slotLabel),
                fromEntityId: redactText(missingId),
                toEntityId: redactText(m.id),
                candidateName: redactText(m.name.isEmpty ? m.id : m.name),
                reason: "Unique entity slug match"
            )
        }

        let tokens = baseSlug.split(separator: "_").map(String.init).filter { $0.count >= 3 }
        if tokens.count >= 2 {
            let tokenMatches = pool.filter { cand in
                guard let cDot = cand.id.firstIndex(of: ".") else { return false }
                let obj = String(cand.id[cand.id.index(after: cDot)...]).lowercased()
                return tokens.allSatisfy { obj.contains($0) }
            }
            if tokenMatches.count == 1, let m = tokenMatches.first {
                return EntityDoctorPatch(
                    slotKey: ref.slotKey,
                    slotLabel: redactText(ref.slotLabel),
                    fromEntityId: redactText(missingId),
                    toEntityId: redactText(m.id),
                    candidateName: redactText(m.name.isEmpty ? m.id : m.name),
                    reason: "Unique keyword match"
                )
            }
        }
        return nil
    }
}
