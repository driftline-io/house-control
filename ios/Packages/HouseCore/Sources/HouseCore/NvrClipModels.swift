import Foundation

public enum NvrEventKind: String, Codable, CaseIterable, Sendable {
    case all
    case person
    case vehicle
    case parcel = "package"
    case pet
    case motion

    public var label: String {
        switch self {
        case .all: return "All"
        case .person: return "Person"
        case .vehicle: return "Vehicle"
        case .parcel: return "Package"
        case .pet: return "Pet"
        case .motion: return "Motion"
        }
    }
}

public struct NvrEventClip: Identifiable, Equatable, Sendable {
    public let id: String
    public let cameraEntityId: String
    public let frigateCamera: String
    public let label: String
    public let kind: NvrEventKind
    public let startMs: Int64
    public let endMs: Int64
    public let clipUrl: String
    public let snapshotUrl: String
    public let score: Double
    public let zone: String
    public let source: String

    public init(
        id: String,
        cameraEntityId: String,
        frigateCamera: String,
        label: String,
        kind: NvrEventKind,
        startMs: Int64,
        endMs: Int64,
        clipUrl: String,
        snapshotUrl: String,
        score: Double = 0.0,
        zone: String = "",
        source: String = "frigate"
    ) {
        self.id = id
        self.cameraEntityId = cameraEntityId
        self.frigateCamera = frigateCamera
        self.label = label
        self.kind = kind
        self.startMs = startMs
        self.endMs = endMs
        self.clipUrl = clipUrl
        self.snapshotUrl = snapshotUrl
        self.score = score
        self.zone = zone
        self.source = source
    }
}

public struct NvrTimelineBucket: Equatable, Sendable {
    public let startFrac: Double
    public let endFrac: Double
    public let count: Int
    public let dominantKind: NvrEventKind?
}

public enum NvrTimelineMath {
    public static let windowMs: Int64 = 24 * 3_600_000

    public static func fractionToEpochMs(_ frac: Double, nowMs: Int64) -> Int64 {
        let clamped = min(1.0, max(0.0, frac))
        let startMs = nowMs - windowMs
        return startMs + Int64(clamped * Double(windowMs))
    }

    public static func epochMsToFraction(_ epochMs: Int64, nowMs: Int64) -> Double {
        guard epochMs > 0 else { return 1.0 }
        let startMs = nowMs - windowMs
        return min(1.0, max(0.0, Double(epochMs - startMs) / Double(windowMs)))
    }

    public static func bucketDensity(clips: [NvrEventClip], nowMs: Int64, buckets: Int = 48) -> [NvrTimelineBucket] {
        let n = min(96, max(4, buckets))
        var counts = Array(repeating: 0, count: n)
        var dominants: [NvrEventKind?] = Array(repeating: nil, count: n)
        let startMs = nowMs - windowMs
        for clip in clips {
            guard clip.startMs > 0, clip.startMs <= nowMs, clip.endMs >= startMs else { continue }
            let frac = epochMsToFraction(clip.startMs, nowMs: nowMs)
            let idx = min(n - 1, max(0, Int(frac * Double(n))))
            counts[idx] += 1
            if let cur = dominants[idx] {
                if priorityOf(clip.kind) > priorityOf(cur) { dominants[idx] = clip.kind }
            } else {
                dominants[idx] = clip.kind
            }
        }
        return (0..<n).map { i in
            NvrTimelineBucket(
                startFrac: Double(i) / Double(n),
                endFrac: Double(i + 1) / Double(n),
                count: counts[i],
                dominantKind: dominants[i]
            )
        }
    }

    public static func clipNearEpoch(clips: [NvrEventClip], targetMs: Int64, toleranceMs: Int64 = 45 * 60_000) -> NvrEventClip? {
        let timed = clips.filter { $0.startMs > 0 }
        guard !timed.isEmpty else { return nil }
        if let direct = timed.first(where: { targetMs >= ($0.startMs - 5_000) && targetMs <= ($0.endMs + 15_000) }) {
            return direct
        }
        return timed.min(by: { abs($0.startMs - targetMs) < abs($1.startMs - targetMs) })
            .flatMap { abs($0.startMs - targetMs) <= toleranceMs ? $0 : nil }
    }

    public static func formatClipTime(_ epochMs: Int64) -> String {
        guard epochMs > 0 else { return "Recorded · recent" }
        return Date(timeIntervalSince1970: Double(epochMs) / 1000.0).formatted(date: .omitted, time: .shortened)
    }

    public static func classifyLabel(_ raw: String) -> NvrEventKind {
        let k = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if k.contains("person") || k.contains("human") || k.contains("face") { return .person }
        if k.contains("package") || k.contains("parcel") || k.contains("box") || k.contains("delivery") { return .parcel }
        if k.contains("car") || k.contains("vehicle") || k.contains("truck") || k.contains("bus") || k.contains("bike") || k.contains("motorcycle") { return .vehicle }
        if k.contains("dog") || k.contains("cat") || k.contains("pet") || k.contains("animal") || k.contains("bird") { return .pet }
        return .motion
    }

    private static func priorityOf(_ kind: NvrEventKind) -> Int {
        switch kind {
        case .person: return 5
        case .parcel: return 4
        case .vehicle: return 3
        case .pet: return 2
        default: return 1
        }
    }
}

public enum FrigateApiParser {
    public static func normalizeClipUrl(_ rawUrl: String, haBaseUrl: String, pinnedFrigateBaseUrl: String = "") -> String? {
        let trimmed = rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let lower = trimmed.lowercased()
        if lower.hasPrefix("file:") || lower.hasPrefix("content:") || lower.hasPrefix("javascript:") || lower.hasPrefix("data:") {
            return nil
        }
        let baseHa = AppConfig.normalizeUrl(haBaseUrl, defaultHttps: false)
        let resolved: String
        if trimmed.hasPrefix("/") {
            guard !baseHa.isEmpty else { return nil }
            resolved = "\(baseHa.trimmingCharacters(in: CharacterSet(charactersIn: "/")))\(trimmed)"
        } else if lower.hasPrefix("http://") || lower.hasPrefix("https://") {
            resolved = trimmed
        } else {
            return nil
        }
        guard let comps = URLComponents(string: resolved),
              (comps.user ?? "").isEmpty, (comps.password ?? "").isEmpty,
              let host = comps.host, !host.isEmpty,
              let scheme = comps.scheme?.lowercased(),
              scheme == "http" || scheme == "https" else {
            return nil
        }
        if !baseHa.isEmpty && Endpoints.isSameOrigin(resolved, base: baseHa) {
            return resolved
        }
        let pinned = AppConfig.normalizeUrl(pinnedFrigateBaseUrl, defaultHttps: false)
        if !pinned.isEmpty && Endpoints.isSameOrigin(resolved, base: pinned) {
            if scheme == "https" || Endpoints.isLocalAddress(resolved) {
                return resolved
            }
        }
        return nil
    }

    public static func parseEventsJson(
        _ rawJson: String,
        cameraEntityId: String,
        haBaseUrl: String,
        pinnedFrigateBaseUrl: String = "",
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> [NvrEventClip] {
        guard let data = rawJson.data(using: .utf8),
              let arr = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return []
        }
        let camSlug = cameraEntityId.split(separator: ".", maxSplits: 1).last.map { String($0).lowercased() } ?? ""
        let baseHa = AppConfig.normalizeUrl(haBaseUrl, defaultHttps: false)
        let pinned = AppConfig.normalizeUrl(pinnedFrigateBaseUrl, defaultHttps: false)
        let cutoffMs = nowMs - NvrTimelineMath.windowMs
        var out: [NvrEventClip] = []

        for o in arr.prefix(120) {
            guard let rawId = o["id"] as? String else { continue }
            let id = rawId.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !id.isEmpty, id.unicodeScalars.allSatisfy({ CharacterSet.alphanumerics.contains($0) || "-_.".unicodeScalars.contains($0) }) else {
                continue
            }
            let eventCam = (o["camera"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !eventCam.isEmpty && !matchesCameraSlug(eventCam, entitySlug: camSlug) { continue }
            if let hasClip = o["has_clip"] as? Bool, !hasClip { continue }
            guard let startSec = (o["start_time"] as? Double) ?? (o["start_time"] as? Int).map(Double.init) else { continue }
            let endSec = (o["end_time"] as? Double) ?? (o["end_time"] as? Int).map(Double.init) ?? (startSec + 12.0)
            let startMs = Int64(startSec * 1000.0)
            let endMs = max(startMs + 2_000, Int64(endSec * 1000.0))
            if endMs < cutoffMs { continue }

            let rawLabel = (o["label"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
            let label = (rawLabel?.isEmpty == false ? rawLabel! : "motion")
            let explicitClip = (o["clip_url"] as? String) ?? ""
            let explicitSnap = (o["thumbnail"] as? String) ?? ""
            let defaultClip = (!pinned.isEmpty && (pinned.hasPrefix("https://") || Endpoints.isLocalAddress(pinned)))
                ? "\(pinned.trimmingCharacters(in: CharacterSet(charactersIn: "/")))/api/events/\(id)/clip.mp4"
                : "/api/frigate/notifications/\(id)/clip.mp4"
            let defaultSnap = (!pinned.isEmpty && (pinned.hasPrefix("https://") || Endpoints.isLocalAddress(pinned)))
                ? "\(pinned.trimmingCharacters(in: CharacterSet(charactersIn: "/")))/api/events/\(id)/thumbnail.jpg"
                : "/api/frigate/notifications/\(id)/thumbnail.jpg"
            guard let clipUrl = normalizeClipUrl(explicitClip.isEmpty ? defaultClip : explicitClip, haBaseUrl: baseHa, pinnedFrigateBaseUrl: pinned) else {
                continue
            }
            let snapUrl = normalizeClipUrl(explicitSnap.isEmpty ? defaultSnap : explicitSnap, haBaseUrl: baseHa, pinnedFrigateBaseUrl: pinned) ?? ""
            let score = (o["top_score"] as? Double) ?? 0.0
            let zone = (o["zones"] as? [String])?.first ?? ""
            let capLabel = label.prefix(1).uppercased() + label.dropFirst()
            out.append(NvrEventClip(
                id: id,
                cameraEntityId: cameraEntityId,
                frigateCamera: eventCam.isEmpty ? camSlug : eventCam,
                label: capLabel,
                kind: NvrTimelineMath.classifyLabel(label),
                startMs: startMs,
                endMs: endMs,
                clipUrl: clipUrl,
                snapshotUrl: snapUrl,
                score: score,
                zone: zone,
                source: "frigate"
            ))
        }
        return out.sorted { lhs, rhs in
            let l = lhs.startMs > 0 ? lhs.startMs : Int64.min
            let r = rhs.startMs > 0 ? rhs.startMs : Int64.min
            return l > r
        }
    }

    private static let streamSuffixes = ["_camera", "_cam", "_hd", "_sd", "_main", "_sub", "_fluent", "_clear"]

    private static func normalizeSlug(_ raw: String) -> String {
        var cur = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        for sfx in streamSuffixes {
            if cur.hasSuffix(sfx), cur.count > sfx.count {
                cur.removeLast(sfx.count)
                break
            }
        }
        return cur
    }

    public static func matchesCameraSlug(_ frigateCamera: String, entitySlug: String) -> Bool {
        let f = normalizeSlug(frigateCamera)
        let s = normalizeSlug(entitySlug)
        guard !f.isEmpty, !s.isEmpty else { return false }
        if f == s { return true }
        return s.hasPrefix("\(f)_") || s.hasPrefix("\(f)-") || f.hasPrefix("\(s)_") || f.hasPrefix("\(s)-")
    }

    public static func extractMediaSourceEpochMs(mediaId: String, title: String) -> Int64 {
        let combined = "\(title) \(mediaId)"
        if let re = try? NSRegularExpression(pattern: #"\b(1\d{9})(?:\.\d+)?\b"#),
           let m = re.firstMatch(in: combined, range: NSRange(combined.startIndex..., in: combined)),
           let r = Range(m.range(at: 1), in: combined),
           let sec = Int64(combined[r]),
           (1_500_000_000...2_500_000_000).contains(sec) {
            return sec * 1000
        }
        if let re = try? NSRegularExpression(pattern: #"(\d{4}-\d{2}-\d{2})[_T ](\d{2})[:-](\d{2})(?:[:-](\d{2}))?"#),
           let m = re.firstMatch(in: combined, range: NSRange(combined.startIndex..., in: combined)),
           let r1 = Range(m.range(at: 1), in: combined),
           let r2 = Range(m.range(at: 2), in: combined),
           let r3 = Range(m.range(at: 3), in: combined) {
            let ss = Range(m.range(at: 4), in: combined).map { String(combined[$0]) } ?? "00"
            let iso = "\(combined[r1])T\(combined[r2]):\(combined[r3]):\(ss)"
            let fmt = DateFormatter()
            fmt.locale = Locale(identifier: "en_US_POSIX")
            fmt.dateFormat = "yyyy-MM-dd'T'HH:mm:ss"
            if let dt = fmt.date(from: iso) {
                return Int64(dt.timeIntervalSince1970 * 1000.0)
            }
        }
        return 0
    }

    public static func collectMediaSourceItems(
        node: JSONObject,
        cameraSlug: String,
        cameraName: String,
        depth: Int = 0
    ) -> [(mediaId: String, title: String, thumb: String?)] {
        guard depth <= 3 else { return [] }
        var out: [(mediaId: String, title: String, thumb: String?)] = []
        let title = node.str("title") ?? ""
        let mediaId = node.str("media_content_id") ?? ""
        let mediaType = (node.str("media_content_type") ?? "").lowercased()
        let canPlay = node.bool("can_play") == true || node.str("can_play") == "true"
        let thumb = node.str("thumbnail")?.nilIfBlank
        if canPlay, !mediaId.isEmpty,
           mediaType.contains("video") || mediaId.lowercased().hasSuffix(".mp4") || mediaId.lowercased().contains("frigate") {
            let hay = "\(title) \(mediaId)".lowercased()
            let clean = normalizeSlug(cameraSlug)
            let tokenMatched: Bool
            if clean.isEmpty {
                tokenMatched = true
            } else if let re = try? NSRegularExpression(pattern: "(?:^|[^a-z0-9])\(NSRegularExpression.escapedPattern(for: clean))(?:[^a-z0-9]|$)") {
                tokenMatched = re.firstMatch(in: hay, range: NSRange(hay.startIndex..., in: hay)) != nil
            } else {
                tokenMatched = false
            }
            if tokenMatched || (cameraName.count >= 3 && hay.contains(cameraName.lowercased())) {
                out.append((mediaId: mediaId, title: title, thumb: thumb))
            }
        }
        if let children = node["children"]?.arrayValue {
            for childVal in children.prefix(40) {
                guard out.count < 40, let child = childVal.objectValue else { break }
                out.append(contentsOf: collectMediaSourceItems(node: child, cameraSlug: cameraSlug, cameraName: cameraName, depth: depth + 1))
            }
        }
        return Array(out.prefix(40))
    }
}
