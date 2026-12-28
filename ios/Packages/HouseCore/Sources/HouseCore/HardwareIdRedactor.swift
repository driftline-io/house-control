import Foundation

/// Clean-room display masker for optional "Hide Hardware IDs" screen-share & screenshot privacy mode.
public enum HardwareIdRedactor {
    public static func maskMac(_ raw: String?, redact: Bool) -> String {
        let clean = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return "" }
        guard redact else { return clean }
        let colonParts = clean.split(separator: ":", omittingEmptySubsequences: true)
        if colonParts.count >= 4 {
            return "\(colonParts[0]):\(colonParts[1]):••:••:••:\(colonParts.last!)"
        }
        let dashParts = clean.split(separator: "-", omittingEmptySubsequences: true)
        if dashParts.count >= 4 {
            return "\(dashParts[0])-\(dashParts[1])-••-••-••-\(dashParts.last!)"
        }
        return clean.count > 4 ? "\(clean.prefix(4))••••" : "••••"
    }

    public static func maskIp(_ raw: String?, redact: Bool) -> String {
        let clean = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return "" }
        guard redact else { return clean }
        let v4 = clean.split(separator: ".", omittingEmptySubsequences: false)
        if v4.count == 4 && v4.allSatisfy({ Int($0).map { (0...255).contains($0) } ?? false }) {
            return "\(v4[0]).\(v4[1]).•••.•••"
        }
        if clean.contains(":") {
            let head = clean.split(separator: ":").first.map(String.init) ?? "fe80"
            return "\(head)::••••"
        }
        return "•••.•••"
    }

    public static func maskCoords(lat: Double?, lon: Double?, redact: Bool) -> String? {
        guard let lat, let lon else { return nil }
        if redact { return "Location hidden" }
        return String(format: "%.4f, %.4f", lat, lon)
    }
}
