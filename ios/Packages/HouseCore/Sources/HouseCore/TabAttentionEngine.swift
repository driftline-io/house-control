import Foundation

public enum TabAttentionSeverity: String, Codable, Equatable, Sendable {
    case critical
    case important
}

public struct TabAttentionItem: Equatable, Identifiable, Sendable {
    public let id: String
    public let tabKey: String // "Areas", "Family", "Security", "Weather", "Energy", "Cars", "Devices"
    public let title: String
    public let detail: String
    public let severity: TabAttentionSeverity
    public let targetSubView: String?
    public let targetAreaId: String?
    public let stickyUntilResolved: Bool
    public let targetChatPeerId: String?
    public let targetMessageId: String?
    public let occurredAtMs: Int64

    public init(
        id: String,
        tabKey: String,
        title: String,
        detail: String,
        severity: TabAttentionSeverity,
        targetSubView: String? = nil,
        targetAreaId: String? = nil,
        stickyUntilResolved: Bool = false,
        targetChatPeerId: String? = nil,
        targetMessageId: String? = nil,
        occurredAtMs: Int64 = 0
    ) {
        self.id = id
        self.tabKey = tabKey
        self.title = title
        self.detail = detail
        self.severity = severity
        self.targetSubView = targetSubView
        self.targetAreaId = targetAreaId
        self.stickyUntilResolved = stickyUntilResolved
        self.targetChatPeerId = targetChatPeerId
        self.targetMessageId = targetMessageId
        self.occurredAtMs = occurredAtMs
    }
}

public struct TabAttentionSummary: Equatable, Sendable {
    public let byTabKey: [String: [TabAttentionItem]]
    public let badgeCountsByKey: [String: Int]
    public let criticalTabKeys: Set<String>
    public let activeIds: Set<String>

    public init(
        byTabKey: [String: [TabAttentionItem]] = [:],
        badgeCountsByKey: [String: Int] = [:],
        criticalTabKeys: Set<String> = [],
        activeIds: Set<String> = []
    ) {
        self.byTabKey = byTabKey
        self.badgeCountsByKey = badgeCountsByKey
        self.criticalTabKeys = criticalTabKeys
        self.activeIds = activeIds
    }
}

/// Computes genuinely important, actionable per-tab attention items for navigation dots and banners.
/// Explicitly excludes routine everyday state (lights on, open blinds, normal AC, playing media, or normal EV charging).
public enum TabAttentionEngine {
    private static let severeWeather: Set<String> = ["lightning", "lightning-rainy", "pouring", "hail", "exceptional"]
    private static let hazardClasses: Set<String> = ["smoke", "gas", "carbon_monoxide", "moisture", "water_leak"]
    private static let applianceDoneStates: Set<String> = ["finished", "complete", "completed", "done", "ready_to_unload"]

    public static func evaluate(
        config: AppConfig,
        entities: [String: Entity],
        mouldRisks: [ClimateIntelligence.RoomMouldRisk] = [],
        unreadFamilyMessages: Int = 0,
        latestUnreadMessage: FamilyMessage? = nil,
        familySenderId: String = "",
        haBrainState: HouseControlProtocol.StateSnapshot? = nil,
        internetOk: Bool? = nil,
        vehicles: [VehicleSnapshot] = [],
        homeBatterySoc: Double? = nil,
        homeBatteryPowerKw: Double? = nil,
        stormOutageActive: Bool = false,
        dismissedIds: Set<String> = [],
        guestActive: Bool = false,
        today: Date = Date(),
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> TabAttentionSummary {
        var raw: [TabAttentionItem] = []

        // 1. Rooms (Areas): only HIGH mould/condensation risks.
        for risk in mouldRisks where risk.severity == .high {
            raw.append(TabAttentionItem(
                id: "mould:\(risk.areaId)",
                tabKey: "Areas",
                title: "High mould risk · \(risk.areaName)",
                detail: risk.reason.isEmpty ? "Check room ventilation or dehumidify." : risk.reason,
                severity: .important,
                targetSubView: "climate",
                targetAreaId: risk.areaId
            ))
        }

        // 2. Family: unread messages (clears automatically when read).
        if !guestActive && unreadFamilyMessages > 0 {
            let peerId = latestUnreadMessage.map { FamilyMessaging.peerId(for: $0, selfId: familySenderId) } ?? FamilyMessaging.familyGroupId
            let detail: String = {
                guard let latest = latestUnreadMessage else { return "Tap View to open Messages." }
                let rawBody = latest.isVoiceNote
                    ? FamilyMessaging.voiceNoteSummaryText(durationSec: latest.audioDurationSec)
                    : latest.text.trimmingCharacters(in: .whitespacesAndNewlines)
                let snippet = String(rawBody.replacingOccurrences(of: "\n", with: " ").prefix(68))
                let trimmedSender = latest.senderName.trimmingCharacters(in: .whitespacesAndNewlines)
                let from = trimmedSender.isEmpty ? "Family" : trimmedSender
                return snippet.isEmpty ? "Tap View to open Messages." : "\(from): \(snippet)"
            }()
            raw.append(TabAttentionItem(
                id: "family:unread",
                tabKey: "Family",
                title: "\(unreadFamilyMessages) unread family message\(unreadFamilyMessages == 1 ? "" : "s")",
                detail: detail,
                severity: .important,
                targetSubView: "family",
                stickyUntilResolved: true,
                targetChatPeerId: peerId,
                targetMessageId: latestUnreadMessage?.id
            ))
        }

        // 3. Security: triggered alarm, hazards, jammed/unlocked locks, open garage/gate, Sentinel, WAN offline.
        for e in entities.values {
            let lowState = e.state.lowercased()
            if e.domain == "alarm_control_panel" && lowState == "triggered" {
                raw.append(TabAttentionItem(
                    id: "alarm:\(e.id)",
                    tabKey: "Security",
                    title: "\(e.name) triggered",
                    detail: "Check Security immediately.",
                    severity: .critical,
                    targetSubView: "security",
                    stickyUntilResolved: true
                ))
            } else if e.domain == "binary_sensor" && e.isOn, let dc = e.str("device_class")?.lowercased(), hazardClasses.contains(dc) {
                let label = dc.replacingOccurrences(of: "_", with: " ").capitalized
                raw.append(TabAttentionItem(
                    id: "hazard:\(e.id)",
                    tabKey: "Security",
                    title: "\(label) alert · \(e.name)",
                    detail: "Active safety sensor requires attention.",
                    severity: .critical,
                    targetSubView: "security",
                    stickyUntilResolved: true
                ))
            } else if e.domain == "lock" && e.available && lowState == "jammed" {
                raw.append(TabAttentionItem(
                    id: "lock_jam:\(e.id)",
                    tabKey: "Security",
                    title: "\(e.name) jammed",
                    detail: "Inspect the lock physically.",
                    severity: .critical,
                    targetSubView: "security",
                    stickyUntilResolved: true
                ))
            } else if e.domain == "lock" && e.available && lowState == "unlocked" {
                raw.append(TabAttentionItem(
                    id: "lock_open:\(e.id)",
                    tabKey: "Security",
                    title: "\(e.name) unlocked",
                    detail: "Review Locks & Cams to lock up.",
                    severity: .important,
                    targetSubView: "security",
                    occurredAtMs: entityChangedMs(e)
                ))
            } else if e.domain == "cover" && e.available && isGarageOrGate(e) && lowState == "open" {
                raw.append(TabAttentionItem(
                    id: "garage_open:\(e.id)",
                    tabKey: "Security",
                    title: "\(e.name) is open",
                    detail: "Tap to view Locks & Cams.",
                    severity: .important,
                    targetSubView: "security",
                    occurredAtMs: entityChangedMs(e)
                ))
            }
        }
        if let incidents = haBrainState?.sentinelIncidents {
            for inc in incidents where !inc.acknowledged && inc.resolvedAtMs == nil && inc.status.lowercased() != "resolved" {
                raw.append(TabAttentionItem(
                    id: "sentinel:\(inc.id)",
                    tabKey: "Security",
                    title: inc.title.isEmpty ? "Network Sentinel alert" : inc.title,
                    detail: inc.summary.isEmpty ? "Review Network tab for details." : inc.summary,
                    severity: inc.severity.lowercased() == "critical" ? .critical : .important,
                    targetSubView: "network",
                    occurredAtMs: inc.updatedAtMs
                ))
            }
        }
        if internetOk == false {
            raw.append(TabAttentionItem(
                id: "wan:offline",
                tabKey: "Security",
                title: "Internet connection offline",
                detail: "Local home controls remain active.",
                severity: .important,
                targetSubView: "network"
            ))
        }

        // 4. Weather: severe weather conditions.
        if let cond = EntityResolver.currentWeatherCondition(config: config, entities: entities)?.lowercased(),
           severeWeather.contains(cond) {
            let label = cond.replacingOccurrences(of: "-", with: " ").capitalized
            raw.append(TabAttentionItem(
                id: "weather:severe:\(cond)",
                tabKey: "Weather",
                title: "Severe weather · \(label)",
                detail: "Check forecast and radar details.",
                severity: .important
            ))
        }

        // 5. Energy: Storm/Outage mode or critically low home battery (<= 15% and not charging).
        if stormOutageActive {
            raw.append(TabAttentionItem(
                id: "energy:storm_outage",
                tabKey: "Energy",
                title: "Storm / Outage mode active",
                detail: "Non-essential loads are protected to preserve battery.",
                severity: .critical,
                stickyUntilResolved: true
            ))
        }
        if let soc = homeBatterySoc, soc.isFinite, soc <= 15.0, (homeBatteryPowerKw ?? 0.0) >= -0.05 {
            raw.append(TabAttentionItem(
                id: "energy:low_battery",
                tabKey: "Energy",
                title: "Home battery low (\(Int(soc.rounded()))%)",
                detail: "Reserve is running low; consider reducing heavy loads.",
                severity: soc <= 10.0 ? .critical : .important
            ))
        }

        // 6. Vehicles: overdue reminders, parked unlocked, or battery/fuel <= 15% while not charging.
        for v in vehicles {
            let odoKm: Double? = v.odometerRaw.map { v.odometerUnit.lowercased().hasPrefix("mi") ? $0 * 1.60934 : $0 }
            for rem in VehicleGarageReminders.evaluateReminders(meta: v.config.garage, currentOdometerKm: odoKm, today: today)
            where rem.urgency == .overdue {
                raw.append(TabAttentionItem(
                    id: "car_rem:\(v.id):\(rem.kind)",
                    tabKey: "Cars",
                    title: "\(v.name) · \(rem.label) overdue",
                    detail: rem.detail,
                    severity: .important
                ))
            }
            if let lk = v.lockEntity, lk.available, lk.state.lowercased() == "unlocked", v.atHome, v.motionState != .driving, !v.lockStateStale {
                raw.append(TabAttentionItem(
                    id: "car_unlock:\(v.id)",
                    tabKey: "Cars",
                    title: "\(v.name) is unlocked",
                    detail: "Check Vehicles to lock it.",
                    severity: .important,
                    occurredAtMs: entityChangedMs(lk)
                ))
            }
            if let pct = v.batteryPct, pct <= 15, !v.isCharging {
                let batEnt = v.config.batteryLevel.isEmpty ? nil : entities[v.config.batteryLevel]
                raw.append(TabAttentionItem(
                    id: "car_low:\(v.id)",
                    tabKey: "Cars",
                    title: "\(v.name) low (\(pct)%)",
                    detail: "Plug in or refuel soon.",
                    severity: .important,
                    occurredAtMs: entityChangedMs(batEnt)
                ))
            }
        }

        // 7. Devices (Manage): vacuum error or finished washer/dryer/dishwasher cycle.
        for v in entities.values where v.domain == "vacuum" && v.available && v.state.lowercased() == "error" {
            raw.append(TabAttentionItem(
                id: "vac_err:\(v.id)",
                tabKey: "Devices",
                title: "\(v.name) needs attention",
                detail: "Vacuum reported an error.",
                severity: .important,
                targetSubView: "devices",
                occurredAtMs: entityChangedMs(v)
            ))
        }
        let ec = config.entities
        let appliances: [(String, String, String)] = [
            ("washer", "Washer", ec.washerStatus),
            ("dryer", "Dryer", ec.dryerStatus),
            ("dishwasher", "Dishwasher", ec.dishwasherStatus),
        ]
        for (kind, label, eid) in appliances where !eid.isEmpty {
            if let apEnt = entities[eid],
               applianceDoneStates.contains(apEnt.state.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()) {
                raw.append(TabAttentionItem(
                    id: "appliance_done:\(kind)",
                    tabKey: "Devices",
                    title: "\(label) finished",
                    detail: "Ready to unload.",
                    severity: .important,
                    targetSubView: "devices",
                    occurredAtMs: entityChangedMs(apEnt)
                ))
            }
        }

        let householdDismissals = haBrainState?.attentionDismissals ?? [:]
        let activeIds = Set(raw.map(\.id))
        let visible = raw.filter {
            !AttentionDismissalSync.isDismissed(
                id: $0.id,
                occurredAtMs: $0.occurredAtMs,
                stickyUntilResolved: $0.stickyUntilResolved,
                localDismissedIds: dismissedIds,
                householdDismissals: householdDismissals,
                nowMs: nowMs
            )
        }
        var byTab: [String: [TabAttentionItem]] = [:]
        var criticalKeys: Set<String> = []
        for item in visible {
            byTab[item.tabKey, default: []].append(item)
            if item.severity == .critical { criticalKeys.insert(item.tabKey) }
        }
        let badgeCounts = byTab.mapValues(\.count)
        return TabAttentionSummary(
            byTabKey: byTab,
            badgeCountsByKey: badgeCounts,
            criticalTabKeys: criticalKeys,
            activeIds: activeIds
        )
    }

    private static func entityChangedMs(_ e: Entity?) -> Int64 {
        guard let lc = e?.lastChanged, lc > 0 else { return 0 }
        return Int64(lc * 1000.0)
    }

    private static func isGarageOrGate(_ e: Entity) -> Bool {
        let dc = e.str("device_class")?.lowercased() ?? ""
        if dc == "garage" || dc == "gate" { return true }
        let low = "\(e.id) \(e.name)".lowercased()
        return low.contains("garage") || low.contains("gate")
    }
}
