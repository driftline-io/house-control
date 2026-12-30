import Foundation

/// Swift 6 parity for mixed-powertrain garage metadata (manual cars without HA integration,
/// parked-spot pin, Bluetooth identifier, and service/registration/insurance reminders).
public struct EvGarageMeta: Codable, Equatable, Hashable, Sendable {
    public var powertrain: String
    public var manualOnly: Bool
    public var licensePlate: String
    public var bluetoothDeviceName: String
    public var parkedLat: Double?
    public var parkedLon: Double?
    public var parkedAtMs: Int64
    public var parkedNote: String
    public var manualOdometerKm: Double?
    public var serviceDueDateIso: String
    public var serviceDueOdometerKm: Double?
    public var regoDueDateIso: String
    public var insuranceDueDateIso: String

    public init(
        powertrain: String = "",
        manualOnly: Bool = false,
        licensePlate: String = "",
        bluetoothDeviceName: String = "",
        parkedLat: Double? = nil,
        parkedLon: Double? = nil,
        parkedAtMs: Int64 = 0,
        parkedNote: String = "",
        manualOdometerKm: Double? = nil,
        serviceDueDateIso: String = "",
        serviceDueOdometerKm: Double? = nil,
        regoDueDateIso: String = "",
        insuranceDueDateIso: String = ""
    ) {
        self.powertrain = powertrain
        self.manualOnly = manualOnly
        self.licensePlate = licensePlate
        self.bluetoothDeviceName = bluetoothDeviceName
        self.parkedLat = parkedLat
        self.parkedLon = parkedLon
        self.parkedAtMs = parkedAtMs
        self.parkedNote = parkedNote
        self.manualOdometerKm = manualOdometerKm
        self.serviceDueDateIso = serviceDueDateIso
        self.serviceDueOdometerKm = serviceDueOdometerKm
        self.regoDueDateIso = regoDueDateIso
        self.insuranceDueDateIso = insuranceDueDateIso
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        powertrain = try c.decodeIfPresent(String.self, forKey: .powertrain) ?? ""
        manualOnly = try c.decodeIfPresent(Bool.self, forKey: .manualOnly) ?? false
        licensePlate = try c.decodeIfPresent(String.self, forKey: .licensePlate) ?? ""
        bluetoothDeviceName = try c.decodeIfPresent(String.self, forKey: .bluetoothDeviceName) ?? ""
        parkedLat = try c.decodeIfPresent(Double.self, forKey: .parkedLat)
        parkedLon = try c.decodeIfPresent(Double.self, forKey: .parkedLon)
        parkedAtMs = try c.decodeIfPresent(Int64.self, forKey: .parkedAtMs) ?? 0
        parkedNote = try c.decodeIfPresent(String.self, forKey: .parkedNote) ?? ""
        manualOdometerKm = try c.decodeIfPresent(Double.self, forKey: .manualOdometerKm)
        serviceDueDateIso = try c.decodeIfPresent(String.self, forKey: .serviceDueDateIso) ?? ""
        serviceDueOdometerKm = try c.decodeIfPresent(Double.self, forKey: .serviceDueOdometerKm)
        regoDueDateIso = try c.decodeIfPresent(String.self, forKey: .regoDueDateIso) ?? ""
        insuranceDueDateIso = try c.decodeIfPresent(String.self, forKey: .insuranceDueDateIso) ?? ""
    }
}

public enum ReminderUrgency: Int, Equatable, Sendable, Comparable {
    case overdue = 0
    case dueSoon = 1
    case ok = 2
    public static func < (lhs: ReminderUrgency, rhs: ReminderUrgency) -> Bool { lhs.rawValue < rhs.rawValue }
}

public struct VehicleReminderItem: Equatable, Sendable, Identifiable {
    public let kind: String
    public let label: String
    public let detail: String
    public let urgency: ReminderUrgency
    public let sortDays: Int
    public var id: String { kind }
}

public enum VehicleGarageReminders {
    public static func normalizePowertrain(_ raw: String?) -> String {
        switch raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "ice", "gas", "petrol", "diesel", "fuel": return "ice"
        case "phev", "hybrid", "plug-in": return "phev"
        case "ev", "electric": return "ev"
        default: return ""
        }
    }

    public static func evaluateReminders(
        meta: EvGarageMeta?,
        currentOdometerKm: Double?,
        today: Date = Date(),
        dueSoonDays: Int = 30,
        dueSoonKm: Double = 1000.0
    ) -> [VehicleReminderItem] {
        guard let meta else { return [] }
        let cal = Calendar(identifier: .gregorian)
        let todayStart = cal.startOfDay(for: today)
        let df = DateFormatter()
        df.calendar = cal
        df.locale = Locale(identifier: "en_US_POSIX")
        df.dateFormat = "yyyy-MM-dd"

        var out: [VehicleReminderItem] = []
        func addDate(_ kind: String, _ label: String, _ rawIso: String) {
            let clean = rawIso.trimmingCharacters(in: .whitespacesAndNewlines)
            guard clean.count >= 10, let dt = df.date(from: String(clean.prefix(10))) else { return }
            let delta = cal.dateComponents([.day], from: todayStart, to: cal.startOfDay(for: dt)).day ?? 0
            let urgency: ReminderUrgency = delta < 0 ? .overdue : (delta <= dueSoonDays ? .dueSoon : .ok)
            let detail: String = {
                if delta < -1 { return "Overdue by \(-delta) days (\(clean))" }
                if delta == -1 { return "Overdue by 1 day (\(clean))" }
                if delta == 0 { return "Due today (\(clean))" }
                if delta == 1 { return "Due tomorrow (\(clean))" }
                return "Due in \(delta) days (\(clean))"
            }()
            out.append(VehicleReminderItem(kind: kind, label: label, detail: detail, urgency: urgency, sortDays: delta))
        }

        addDate("service_date", "Service due", meta.serviceDueDateIso)
        addDate("rego", "Registration", meta.regoDueDateIso)
        addDate("insurance", "Insurance", meta.insuranceDueDateIso)

        if let dueKm = meta.serviceDueOdometerKm, dueKm.isFinite, dueKm > 0,
           let curKm = currentOdometerKm, curKm.isFinite, curKm >= 0 {
            let rem = dueKm - curKm
            let urgency: ReminderUrgency = rem < 0 ? .overdue : (rem <= dueSoonKm ? .dueSoon : .ok)
            let detail = rem < 0
                ? "Overdue by \(Int((-rem).rounded())) km (target \(Int(dueKm.rounded())) km)"
                : "In \(Int(rem.rounded())) km (at \(Int(dueKm.rounded())) km)"
            out.append(VehicleReminderItem(kind: "service_km", label: "Service (odometer)", detail: detail, urgency: urgency, sortDays: Int((rem / 50.0).rounded())))
        }

        return out.sorted { lhs, rhs in
            if lhs.urgency != rhs.urgency { return lhs.urgency < rhs.urgency }
            if lhs.sortDays != rhs.sortDays { return lhs.sortDays < rhs.sortDays }
            return lhs.label < rhs.label
        }
    }

    public static func matchesCarBluetoothName(configuredName: String, deviceName: String?) -> Bool {
        let cfg = configuredName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let dev = deviceName?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        guard cfg.count >= 3, dev.count >= 3 else { return false }
        return dev == cfg || dev.contains(cfg) || cfg.contains(dev)
    }

    public static func formatParkedAge(parkedAtMs: Int64, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> String {
        guard parkedAtMs > 0 else { return "" }
        let mins = max(0, nowMs - parkedAtMs) / 60_000
        if mins < 1 { return "Just now" }
        if mins < 60 { return "\(mins)m ago" }
        if mins < 1440 { return "\(mins / 60)h ago" }
        return "\(mins / 1440)d ago"
    }

    public static func buildAppleMapsURL(lat: Double, lon: Double, label: String) -> URL? {
        let enc = (label.isEmpty ? "Parked Car" : label).addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "Car"
        return URL(string: "https://maps.apple.com/?ll=\(lat),\(lon)&q=\(enc)")
    }
}
