import Foundation

/// Pure Swift 6 parity for Wave 3 household care, sample home, command receipts,
/// handover sheets, measured bill impact, utility splitting, and TLS pin storage.

// MARK: - Sample Home Preview Catalog

public enum SampleHomeCatalog {
    public struct SampleLight: Identifiable, Equatable, Sendable {
        public let id: String
        public let name: String
        public let room: String
        public var isOn: Bool
        public var brightnessPct: Int

        public init(id: String, name: String, room: String, isOn: Bool = false, brightnessPct: Int = 80) {
            self.id = id
            self.name = name
            self.room = room
            self.isOn = isOn
            self.brightnessPct = min(max(brightnessPct, 0), 100)
        }
    }

    public struct SampleHomeState: Equatable, Sendable {
        public var lights: [SampleLight]
        public var activeProfile: String
        public var frontDoorLocked: Bool
        public var bedroomTvAwake: Bool
        public var statusMessage: String

        public init(
            lights: [SampleLight] = SampleHomeCatalog.defaultLights,
            activeProfile: String = "home",
            frontDoorLocked: Bool = true,
            bedroomTvAwake: Bool = true,
            statusMessage: String = "Sample preview — nothing leaves this device."
        ) {
            self.lights = lights
            self.activeProfile = activeProfile
            self.frontDoorLocked = frontDoorLocked
            self.bedroomTvAwake = bedroomTvAwake
            self.statusMessage = statusMessage
        }
    }

    public static let defaultLights: [SampleLight] = [
        SampleLight(id: "light.living", name: "Living Room Ceiling", room: "Living Room", isOn: true, brightnessPct: 75),
        SampleLight(id: "light.kitchen", name: "Kitchen Island", room: "Kitchen", isOn: true, brightnessPct: 90),
        SampleLight(id: "light.kids", name: "Kids Room Lamp", room: "Kids Room", isOn: true, brightnessPct: 60),
        SampleLight(id: "light.porch", name: "Porch Light", room: "Entry", isOn: false, brightnessPct: 100),
    ]

    public static func toggleLight(_ state: SampleHomeState, lightId: String) -> SampleHomeState {
        var next = state
        guard let idx = next.lights.firstIndex(where: { $0.id == lightId }) else { return state }
        next.lights[idx].isOn.toggle()
        let l = next.lights[idx]
        next.statusMessage = "\(l.name) turned \(l.isOn ? "on" : "off")"
        return next
    }

    public static func applyProfile(_ state: SampleHomeState, profile: String) -> SampleHomeState {
        var next = state
        let clean = profile.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        next.activeProfile = clean
        switch clean {
        case "night":
            next.lights = next.lights.map { l in
                var copy = l
                copy.isOn = l.id == "light.porch" || l.id == "light.kids"
                copy.brightnessPct = l.id == "light.kids" ? 15 : 40
                return copy
            }
            next.frontDoorLocked = true
            next.statusMessage = "Night profile applied — door locked, lamps dimmed."
        case "away":
            next.lights = next.lights.map { var c = $0; c.isOn = false; return c }
            next.frontDoorLocked = true
            next.bedroomTvAwake = false
            next.statusMessage = "Away profile applied — all lights off, locked up."
        case "eco":
            next.lights = next.lights.map { var c = $0; c.brightnessPct = min(c.brightnessPct, 50); return c }
            next.statusMessage = "Eco profile applied — capped lighting at 50%."
        default:
            next.activeProfile = "home"
            next.lights = defaultLights
            next.statusMessage = "Home profile applied."
        }
        return next
    }

    public static func toggleFrontDoorLock(_ state: SampleHomeState) -> SampleHomeState {
        var next = state
        next.frontDoorLocked.toggle()
        next.statusMessage = next.frontDoorLocked ? "Front door locked." : "Front door unlocked."
        return next
    }

    public static func runBedtimeCheck(_ state: SampleHomeState) -> SampleHomeState {
        var next = state
        var dimmed = 0
        next.lights = next.lights.map { l in
            var copy = l
            if l.room.lowercased().contains("kid") && l.isOn && l.brightnessPct > 15 {
                copy.brightnessPct = 15
                dimmed += 1
            }
            return copy
        }
        let hadTv = next.bedroomTvAwake
        next.bedroomTvAwake = false
        next.frontDoorLocked = true
        next.statusMessage = "Bedtime check complete — dimmed \(dimmed) lamp(s), door locked\(hadTv ? ", sleeping-room TV quieted" : "")."
        return next
    }
}

// MARK: - Command Receipt Tracker (5-Action Tray)

public enum ReceiptStatus: String, Codable, Equatable, Sendable {
    case sending
    case confirmed
    case failed
}

public struct CommandReceipt: Identifiable, Codable, Equatable, Sendable {
    public let id: String
    public let entityId: String
    public let domain: String
    public let service: String
    public let label: String
    public let undoService: String?
    public let createdAtMs: Int64
    public var status: ReceiptStatus

    public init(
        id: String = UUID().uuidString,
        entityId: String,
        domain: String,
        service: String,
        label: String,
        undoService: String? = nil,
        createdAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        status: ReceiptStatus = .sending
    ) {
        self.id = id
        self.entityId = entityId
        self.domain = domain
        self.service = service
        self.label = label
        self.undoService = undoService
        self.createdAtMs = createdAtMs
        self.status = status
    }
}

public enum CommandReceiptTracker {
    public static let maxReceipts = 5

    public static func record(_ existing: [CommandReceipt], receipt: CommandReceipt) -> [CommandReceipt] {
        Array(([receipt] + existing.filter { $0.id != receipt.id }).prefix(maxReceipts))
    }

    public static func mark(_ existing: [CommandReceipt], id: String, status: ReceiptStatus) -> [CommandReceipt] {
        existing.map { r in
            guard r.id == id else { return r }
            var copy = r
            copy.status = status
            return copy
        }
    }

    public static func dismiss(_ existing: [CommandReceipt], id: String) -> [CommandReceipt] {
        existing.filter { $0.id != id }
    }
}

// MARK: - Alert Ownership & Urgent Receipts

public enum AlertOwnershipPolicy {
    public static let defaultClaimMs: Int64 = 4 * 60 * 60 * 1000
    public static let defaultSnoozeMs: Int64 = 20 * 60 * 1000

    public struct AlertClaim: Equatable, Sendable {
        public let alertKey: String
        public let claimedBy: String
        public let status: String
        public let expiresAtMs: Int64

        public init(alertKey: String, claimedBy: String, status: String, expiresAtMs: Int64) {
            self.alertKey = alertKey
            self.claimedBy = claimedBy
            self.status = status
            self.expiresAtMs = expiresAtMs
        }
    }

    public static func createClaim(
        alertKey: String,
        actor: String,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> AlertClaim {
        let cleanActor = actor.trimmingCharacters(in: .whitespacesAndNewlines)
        return AlertClaim(
            alertKey: alertKey.trimmingCharacters(in: .whitespacesAndNewlines),
            claimedBy: cleanActor.isEmpty ? "Household" : cleanActor,
            status: "claimed",
            expiresAtMs: nowMs + defaultClaimMs
        )
    }

    public static func createSnooze(
        alertKey: String,
        actor: String,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        snoozeMs: Int64 = defaultSnoozeMs
    ) -> AlertClaim {
        let cleanActor = actor.trimmingCharacters(in: .whitespacesAndNewlines)
        return AlertClaim(
            alertKey: alertKey.trimmingCharacters(in: .whitespacesAndNewlines),
            claimedBy: cleanActor.isEmpty ? "Household" : cleanActor,
            status: "snoozed",
            expiresAtMs: nowMs + max(60_000, snoozeMs)
        )
    }

    public static func isSilenced(_ claim: AlertClaim?, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Bool {
        guard let claim else { return false }
        return nowMs < claim.expiresAtMs
    }
}

public enum UrgentReceiptPolicy {
    public static func formatSeenAck(readerName: String) -> String {
        let clean = readerName.trimmingCharacters(in: .whitespacesAndNewlines)
        return "Seen ✓ (\(clean.isEmpty ? "Member" : clean))"
    }

    public static func extractSeenReaders(_ replies: [String]) -> [String] {
        var out: [String] = []
        var seen: Set<String> = []
        for raw in replies {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard trimmed.lowercased().hasPrefix("seen"),
                  let open = trimmed.firstIndex(of: "("),
                  let close = trimmed.lastIndex(of: ")"),
                  open < close else { continue }
            let name = String(trimmed[trimmed.index(after: open)..<close]).trimmingCharacters(in: .whitespacesAndNewlines)
            if !name.isEmpty, !seen.contains(name) {
                seen.insert(name)
                out.append(name)
            }
        }
        return out
    }

    public static func formatSeenSummary(_ readers: [String]) -> String {
        if readers.isEmpty { return "No read receipts yet" }
        if readers.count == 1 { return "Seen by \(readers[0])" }
        return "Seen by \(readers.joined(separator: ", "))"
    }

    public static func needsUnreadNudge(
        sentAtMs: Int64,
        readers: [String],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        thresholdMs: Int64 = 5 * 60 * 1000
    ) -> Bool {
        readers.isEmpty && (nowMs - sentAtMs) >= thresholdMs
    }
}

// MARK: - Bedtime Quiet Check & Settled Streak

public enum BedtimeQuietCheckEngine {
    public static let defaultSleepingKeywords: Set<String> = ["bed", "kid", "kids", "nursery", "sleep", "hall", "hallway"]

    public struct SimpleArea: Equatable, Sendable {
        public let id: String
        public let name: String
        public init(id: String, name: String) { self.id = id; self.name = name }
    }

    public struct SimpleLight: Equatable, Sendable {
        public let id: String
        public let name: String
        public let areaId: String
        public let isOn: Bool
        public let brightnessPct: Int
        public init(id: String, name: String, areaId: String, isOn: Bool, brightnessPct: Int) {
            self.id = id; self.name = name; self.areaId = areaId; self.isOn = isOn; self.brightnessPct = brightnessPct
        }
    }

    public struct SimpleTvRoom: Equatable, Sendable {
        public let roomId: String
        public let name: String
        public let areaId: String
        public let isOn: Bool
        public let streamerAwake: Bool
        public init(roomId: String, name: String, areaId: String, isOn: Bool, streamerAwake: Bool) {
            self.roomId = roomId; self.name = name; self.areaId = areaId; self.isOn = isOn; self.streamerAwake = streamerAwake
        }
    }

    public struct BedtimeQuietPlan: Equatable, Sendable {
        public let dimLightIds: [String]
        public let livingTvCaps: [String]
        public let awakeSleepingStreamers: [String]
        public let sleepingAreaIds: Set<String>
        public let summary: String
    }

    public static func evaluate(
        areas: [SimpleArea],
        lights: [SimpleLight],
        tvRooms: [SimpleTvRoom] = [],
        sleepingKeywords: Set<String> = defaultSleepingKeywords
    ) -> BedtimeQuietPlan {
        let sleepingIds = Set(areas.filter { a in
            let low = a.name.lowercased()
            return sleepingKeywords.contains { low.contains($0) }
        }.map(\.id))

        let dimLights = lights.filter { $0.isOn && sleepingIds.contains($0.areaId) && $0.brightnessPct > 15 }.map(\.id)
        let livingCaps = tvRooms.filter { $0.isOn && !sleepingIds.contains($0.areaId) }.map(\.roomId)
        let awakeSleeping = tvRooms.filter { ($0.isOn || $0.streamerAwake) && sleepingIds.contains($0.areaId) }
            .map { $0.name.isEmpty ? $0.roomId : $0.name }

        var parts: [String] = []
        if !dimLights.isEmpty { parts.append("Dim \(dimLights.count) light(s) to 15%") }
        if !livingCaps.isEmpty { parts.append("Cap \(livingCaps.count) living TV(s) at 35%") }
        if !awakeSleeping.isEmpty { parts.append("Awake in sleeping room: \(awakeSleeping.joined(separator: ", "))") }
        let summary = parts.isEmpty ? "Everything is already quiet for bedtime." : parts.joined(separator: " · ")
        return BedtimeQuietPlan(
            dimLightIds: dimLights,
            livingTvCaps: livingCaps,
            awakeSleepingStreamers: awakeSleeping,
            sleepingAreaIds: sleepingIds,
            summary: summary
        )
    }
}

public enum SettledStreakEngine {
    public struct StreakState: Equatable, Sendable {
        public let streakNights: Int
        public let lastDateIso: String
        public init(streakNights: Int = 0, lastDateIso: String = "") {
            self.streakNights = streakNights
            self.lastDateIso = lastDateIso
        }
    }

    public static func recordNight(
        prev: StreakState,
        dateIso: String,
        allDoorsLocked: Bool,
        standbyClean: Bool
    ) -> StreakState {
        let cleanDate = String(dateIso.trimmingCharacters(in: .whitespacesAndNewlines).prefix(10))
        guard !cleanDate.isEmpty else { return prev }
        if !allDoorsLocked || !standbyClean {
            return StreakState(streakNights: 0, lastDateIso: cleanDate)
        }
        if prev.lastDateIso == cleanDate { return prev }
        return StreakState(streakNights: prev.streakNights + 1, lastDateIso: cleanDate)
    }

    public static func morningGreeting(_ state: StreakState) -> (String, String)? {
        guard state.streakNights >= 1 else { return nil }
        let n = state.streakNights
        return ("\(n) settled night\(n == 1 ? "" : "s") in a row", "All doors locked & standby clean")
    }
}

// MARK: - Printable Handover Sheet

public enum HandoverPacketEngine {
    public struct HandoverConfig: Equatable, Sendable {
        public let homeName: String
        public let guestWifiSsid: String
        public let guestWifiPassword: String
        public let waterShutoff: String
        public let gasShutoff: String
        public let breakerPanel: String
        public let emergencyContacts: String
        public let manualLockTips: String
        public let expiresAtIso: String

        public init(
            homeName: String,
            guestWifiSsid: String = "",
            guestWifiPassword: String = "",
            waterShutoff: String = "",
            gasShutoff: String = "",
            breakerPanel: String = "",
            emergencyContacts: String = "",
            manualLockTips: String = "",
            expiresAtIso: String = ""
        ) {
            self.homeName = homeName
            self.guestWifiSsid = guestWifiSsid
            self.guestWifiPassword = guestWifiPassword
            self.waterShutoff = waterShutoff
            self.gasShutoff = gasShutoff
            self.breakerPanel = breakerPanel
            self.emergencyContacts = emergencyContacts
            self.manualLockTips = manualLockTips
            self.expiresAtIso = expiresAtIso
        }
    }

    public static func escapeHtml(_ raw: String) -> String {
        raw
            .replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
            .replacingOccurrences(of: "\"", with: "&quot;")
            .replacingOccurrences(of: "'", with: "&#39;")
    }

    public static func buildMarkdown(_ cfg: HandoverConfig) -> String {
        var lines: [String] = []
        let home = cfg.homeName.isEmpty ? "Home" : cfg.homeName
        lines.append("# \(home) — Handover & Outage Sheet")
        if !cfg.expiresAtIso.isEmpty { lines.append("_Valid until: \(cfg.expiresAtIso)_") }
        lines.append("")
        if !cfg.guestWifiSsid.isEmpty {
            lines.append("## Guest Wi-Fi")
            lines.append("- **Network:** \(cfg.guestWifiSsid)")
            if !cfg.guestWifiPassword.isEmpty { lines.append("- **Password:** \(cfg.guestWifiPassword)") }
            lines.append("")
        }
        lines.append("## Utility Shutoffs")
        lines.append("- **Water main:** \(cfg.waterShutoff.isEmpty ? "Not specified" : cfg.waterShutoff)")
        lines.append("- **Gas shutoff:** \(cfg.gasShutoff.isEmpty ? "Not specified" : cfg.gasShutoff)")
        lines.append("- **Breaker panel:** \(cfg.breakerPanel.isEmpty ? "Not specified" : cfg.breakerPanel)")
        lines.append("")
        lines.append("## Emergency Contacts")
        lines.append(cfg.emergencyContacts.isEmpty ? "Add local contacts before printing." : cfg.emergencyContacts)
        lines.append("")
        lines.append("## Manual Access & Lock Tips")
        lines.append(cfg.manualLockTips.isEmpty ? "Keep a spare physical key accessible during power outages." : cfg.manualLockTips)
        return lines.joined(separator: "\n")
    }

    public static func buildPrintableHtml(_ cfg: HandoverConfig) -> String {
        let home = escapeHtml(cfg.homeName.isEmpty ? "Home" : cfg.homeName)
        let expiry = cfg.expiresAtIso.isEmpty ? "" : "<p class=\"meta\">Valid until: \(escapeHtml(cfg.expiresAtIso))</p>"
        let wifi: String
        if cfg.guestWifiSsid.isEmpty {
            wifi = ""
        } else {
            let pw = cfg.guestWifiPassword.isEmpty ? "" : "<b>Password:</b> \(escapeHtml(cfg.guestWifiPassword))"
            wifi = "<section><h2>Guest Wi-Fi</h2><p><b>Network:</b> \(escapeHtml(cfg.guestWifiSsid))<br>\(pw)</p></section>"
        }
        let water = escapeHtml(cfg.waterShutoff.isEmpty ? "Not specified" : cfg.waterShutoff)
        let gas = escapeHtml(cfg.gasShutoff.isEmpty ? "Not specified" : cfg.gasShutoff)
        let breaker = escapeHtml(cfg.breakerPanel.isEmpty ? "Not specified" : cfg.breakerPanel)
        let contacts = escapeHtml(cfg.emergencyContacts.isEmpty ? "Add local contacts before printing." : cfg.emergencyContacts).replacingOccurrences(of: "\n", with: "<br>")
        let locks = escapeHtml(cfg.manualLockTips.isEmpty ? "Keep a spare physical key accessible during power outages." : cfg.manualLockTips).replacingOccurrences(of: "\n", with: "<br>")
        return """
        <!doctype html><html lang="en"><head><meta charset="utf-8"><title>\(home) Handover Sheet</title>
        <style>body{font-family:-apple-system,Helvetica,sans-serif;max-width:720px;margin:24px auto;padding:16px;color:#111;line-height:1.45}h1{font-size:24px;margin-bottom:4px}.meta{color:#555;font-size:13px;margin-top:0}section{border:1px solid #d4d4d8;border-radius:10px;padding:12px 14px;margin:12px 0}h2{font-size:14px;text-transform:uppercase;letter-spacing:.06em;margin:0 0 6px;color:#334155}</style></head>
        <body><h1>\(home) — Handover &amp; Outage Sheet</h1>\(expiry)\(wifi)
        <section><h2>Utility Shutoffs</h2><p><b>Water main:</b> \(water)<br><b>Gas shutoff:</b> \(gas)<br><b>Breaker panel:</b> \(breaker)</p></section>
        <section><h2>Emergency Contacts</h2><p>\(contacts)</p></section>
        <section><h2>Manual Access &amp; Lock Tips</h2><p>\(locks)</p></section></body></html>
        """
    }
}

// MARK: - Reliability Scorecard, Measured Bill Impact & Utility Split

public enum ReliabilityScorecardEngine {
    public static let minActions = 5

    public struct ReceiptSample: Equatable, Sendable {
        public let confirmed: Bool
        public let failed: Bool
        public let latencyMs: Int64?

        public init(confirmed: Bool, failed: Bool, latencyMs: Int64? = nil) {
            self.confirmed = confirmed
            self.failed = failed
            self.latencyMs = latencyMs
        }
    }

    public struct Scorecard: Equatable, Sendable {
        public let totalActions: Int
        public let verifiedIn10s: Int
        public let failedActions: Int
        public let verifiedPct: Double
        public let medianLatencyMs: Int64?
        public let hasEnoughData: Bool
        public let badgeText: String
    }

    public static func evaluate(_ samples: [ReceiptSample]) -> Scorecard {
        let total = samples.count
        let verified = samples.filter { $0.confirmed && !$0.failed && ($0.latencyMs == nil || ($0.latencyMs ?? 0) <= 10_000) }.count
        let failed = samples.filter(\.failed).count
        let pct = total > 0 ? ((Double(verified) / Double(total)) * 1000.0).rounded() / 10.0 : 0.0
        let sortedLat = samples.compactMap { s in s.latencyMs.flatMap { $0 >= 0 ? $0 : nil } }.sorted()
        let median = sortedLat.isEmpty ? nil : sortedLat[sortedLat.count / 2]
        let enough = total >= minActions
        let badge = enough
            ? "\(pct)% verified in 10s" + (median.map { " · \($0)ms median" } ?? "")
            : "Collecting data (\(total)/\(minActions) verified actions)"
        return Scorecard(
            totalActions: total,
            verifiedIn10s: verified,
            failedActions: failed,
            verifiedPct: pct,
            medianLatencyMs: median,
            hasEnoughData: enough,
            badgeText: badge
        )
    }
}

public enum MeasuredBillImpactEngine {
    public static let minDays = 7

    public struct DailyMeterSample: Equatable, Sendable {
        public let dateIso: String
        public let peakKwh: Double
        public let offPeakKwh: Double
        public let exportKwh: Double
        public let peakRate: Double
        public let offPeakRate: Double
        public let feedInRate: Double
        public let shiftedKwh: Double
        public let dailySupply: Double

        public init(
            dateIso: String,
            peakKwh: Double,
            offPeakKwh: Double,
            exportKwh: Double,
            peakRate: Double,
            offPeakRate: Double,
            feedInRate: Double,
            shiftedKwh: Double = 0,
            dailySupply: Double = 0
        ) {
            self.dateIso = dateIso
            self.peakKwh = peakKwh
            self.offPeakKwh = offPeakKwh
            self.exportKwh = exportKwh
            self.peakRate = peakRate
            self.offPeakRate = offPeakRate
            self.feedInRate = feedInRate
            self.shiftedKwh = shiftedKwh
            self.dailySupply = dailySupply
        }
    }

    public struct BillImpactReport: Equatable, Sendable {
        public let hasEnoughData: Bool
        public let daysCount: Int
        public let netBillCost: Double
        public let estimatedSavingsMid: Double
        public let savingsLow: Double
        public let savingsHigh: Double
        public let headline: String
    }

    public static func buildDailySamplesFromRecorder(
        importByDayKwh: [String: Double],
        exportByDayKwh: [String: Double],
        solarByDayKwh: [String: Double],
        peakRate: Double,
        offPeakRate: Double,
        exportRate: Double,
        dailySupply: Double = 0
    ) -> [DailyMeterSample] {
        let safePeak = (peakRate.isFinite && peakRate >= 0) ? peakRate : 0
        let safeOff = (offPeakRate.isFinite && offPeakRate >= 0) ? offPeakRate : 0
        let safeExp = (exportRate.isFinite && exportRate >= 0) ? exportRate : 0
        let safeSup = (dailySupply.isFinite && dailySupply >= 0) ? dailySupply : 0
        let days = Set(importByDayKwh.keys).union(exportByDayKwh.keys).union(solarByDayKwh.keys).sorted()
        return days.compactMap { day in
            let imp = importByDayKwh[day].flatMap { ($0.isFinite && $0 >= 0) ? $0 : nil } ?? 0
            let exp = exportByDayKwh[day].flatMap { ($0.isFinite && $0 >= 0) ? $0 : nil } ?? 0
            let sol = solarByDayKwh[day].flatMap { ($0.isFinite && $0 >= 0) ? $0 : nil } ?? 0
            if imp <= 0 && exp <= 0 && sol <= 0 { return nil }
            return DailyMeterSample(
                dateIso: day,
                peakKwh: imp * 0.45,
                offPeakKwh: imp * 0.55,
                exportKwh: exp,
                peakRate: safePeak,
                offPeakRate: safeOff,
                feedInRate: safeExp,
                shiftedKwh: max(0, sol - exp),
                dailySupply: safeSup
            )
        }
    }

    public static func evaluate(_ samples: [DailyMeterSample], currencySymbol: String = "$") -> BillImpactReport {
        let valid = samples.filter {
            $0.peakKwh.isFinite && $0.offPeakKwh.isFinite && $0.exportKwh.isFinite &&
                $0.peakRate >= 0 && $0.offPeakRate >= 0 && $0.feedInRate >= 0
        }
        guard valid.count >= minDays else {
            return BillImpactReport(
                hasEnoughData: false,
                daysCount: valid.count,
                netBillCost: 0,
                estimatedSavingsMid: 0,
                savingsLow: 0,
                savingsHigh: 0,
                headline: "Not enough data (\(valid.count)/\(minDays) days)"
            )
        }
        let netCost = valid.reduce(0.0) { acc, s in
            acc + (s.peakKwh * s.peakRate) + (s.offPeakKwh * s.offPeakRate) - (s.exportKwh * s.feedInRate) + s.dailySupply
        }
        let mid = max(0.0, valid.reduce(0.0) { acc, s in
            let spread = max(0.0, s.peakRate - s.offPeakRate)
            return acc + max(0.0, s.shiftedKwh) * spread + max(0.0, s.exportKwh) * s.feedInRate
        })
        let low = mid * 0.85
        let high = mid * 1.15
        let fmtLow = String(format: "%.2f", low)
        let fmtHigh = String(format: "%.2f", high)
        return BillImpactReport(
            hasEnoughData: true,
            daysCount: valid.count,
            netBillCost: netCost,
            estimatedSavingsMid: mid,
            savingsLow: low,
            savingsHigh: high,
            headline: "Measured range: \(currencySymbol)\(fmtLow)–\(currencySymbol)\(fmtHigh) over \(valid.count) days"
        )
    }
}

public enum UtilitySplitEngine {
    public struct ResidentShare: Equatable, Sendable {
        public let name: String
        public let sharedPortion: Double
        public let dedicatedMeterCost: Double
        public let totalOwed: Double
    }

    public static func computeMonthlySplit(
        totalEnergyCost: Double,
        residentNames: [String],
        dedicatedMeterCostsByResident: [String: Double] = [:]
    ) -> [ResidentShare] {
        var unique: [String] = []
        var seen: Set<String> = []
        for raw in residentNames {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty && !seen.contains(trimmed) {
                seen.insert(trimmed)
                unique.append(trimmed)
            }
        }
        guard !unique.isEmpty else { return [] }
        let cleanTotal = (totalEnergyCost.isFinite && totalEnergyCost >= 0) ? totalEnergyCost : 0
        let dedicatedSum = unique.reduce(0.0) { acc, name in
            acc + (dedicatedMeterCostsByResident[name].flatMap { ($0.isFinite && $0 >= 0) ? $0 : nil } ?? 0)
        }
        let sharedPool = max(0, cleanTotal - dedicatedSum)
        let perResident = sharedPool / Double(unique.count)
        return unique.map { name in
            let dedicated = dedicatedMeterCostsByResident[name].flatMap { ($0.isFinite && $0 >= 0) ? $0 : nil } ?? 0
            let roundedShared = (perResident * 100.0).rounded() / 100.0
            let roundedDedicated = (dedicated * 100.0).rounded() / 100.0
            return ResidentShare(
                name: name,
                sharedPortion: roundedShared,
                dedicatedMeterCost: roundedDedicated,
                totalOwed: ((roundedShared + roundedDedicated) * 100.0).rounded() / 100.0
            )
        }
    }
}

// MARK: - TLS Pin Store

public final class TlsPinStore: Sendable {
    public static let storageKey = "house_console.tls_pins.json"
    private let store: KeyValueStore

    public init(store: KeyValueStore) {
        self.store = store
    }

    public func load() -> [String: EnergyArbiterAndReliability.TlsCertPin] {
        guard let raw = store.string(forKey: Self.storageKey),
              let data = raw.data(using: .utf8),
              let decoded = try? JSONDecoder().decode([String: EnergyArbiterAndReliability.TlsCertPin].self, from: data) else {
            return [:]
        }
        return decoded
    }

    private func persist(_ pins: [String: EnergyArbiterAndReliability.TlsCertPin]) {
        guard let data = try? JSONEncoder().encode(pins),
              let str = String(data: data, encoding: .utf8) else { return }
        store.set(str, forKey: Self.storageKey)
    }

    public func savePin(hostPort: String, sha256Hex: String) -> [String: EnergyArbiterAndReliability.TlsCertPin] {
        let key = hostPort.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let hash = sha256Hex.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !key.isEmpty, !hash.isEmpty else { return load() }
        var pins = load()
        pins[key] = EnergyArbiterAndReliability.TlsCertPin(hostPort: key, sha256Hex: hash)
        persist(pins)
        return pins
    }

    public func removePin(hostPort: String) -> [String: EnergyArbiterAndReliability.TlsCertPin] {
        var pins = load()
        pins.removeValue(forKey: hostPort.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())
        persist(pins)
        return pins
    }

    public func verify(hostPort: String, presentedSha256: String) -> EnergyArbiterAndReliability.TlsPinVerdict {
        EnergyArbiterAndReliability.verifyTlsPin(hostPort: hostPort, presentedSha256: presentedSha256, pins: load())
    }
}
