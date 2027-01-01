import Foundation

/// Cross-platform `house_control` Home Assistant integration protocol constants,
/// snake_case payload builders, and delta-event parsers matching Android `:core-ha`
/// and `home-assistant/custom_components/house_control`.
public enum HouseControlProtocol {
    public static let protocolVersion = "2.1.0"
    public static let minClientProtocol = "2.0.0"
    public static let errVersionConflict = "version_conflict"

    public static let cmdPing = "house_control/ping"
    public static let cmdGetState = "house_control/get_state"
    public static let cmdSubscribe = "house_control/subscribe"
    public static let cmdUpdateConfig = "house_control/update_config"
    public static let cmdAckBaton = "house_control/ack_baton"
    public static let cmdClaimAppliance = "house_control/claim_appliance"
    public static let cmdAddPromise = "house_control/add_promise"
    public static let cmdDeletePromise = "house_control/delete_promise"
    public static let cmdSyncPromises = "house_control/sync_promises"
    public static let cmdSyncThermostats = "house_control/sync_thermostats"
    public static let cmdSyncLightSchedules = "house_control/sync_light_schedules"
    public static let cmdSkipLightSchedule = "house_control/skip_light_schedule"
    public static let cmdOverrideLightSchedule = "house_control/override_light_schedule"
    public static let cmdTriggerLightSchedule = "house_control/trigger_light_schedule"
    public static let cmdClearRescue = "house_control/clear_rescue"
    public static let cmdSetEnergyWatch = "house_control/set_energy_watch"
    public static let cmdRecordKeptQuiet = "house_control/record_kept_quiet"
    public static let cmdSetAutomationRespect = "house_control/set_automation_respect"
    public static let cmdRehearseEmergency = "house_control/rehearse_emergency"
    public static let cmdReportPanelState = "house_control/report_panel_state"
    public static let cmdSetPanelOption = "house_control/set_panel_option"
    public static let cmdAckSentinelIncident = "house_control/ack_sentinel_incident"
    public static let cmdConfigureSentinel = "house_control/configure_sentinel"
    public static let cmdCalibratePanelLux = "house_control/calibrate_panel_lux"
    public static let cmdExportBackup = "house_control/export_backup"
    public static let cmdRestoreBackup = "house_control/restore_backup"
    public static let cmdAuditRepairs = "house_control/audit_repairs"
    public static let cmdConfigurePresence = "house_control/configure_presence"
    public static let cmdRecordPresenceSpot = "house_control/record_presence_spot"
    public static let cmdIngestBleSightings = "house_control/ingest_ble_sightings"
    public static let cmdConfigureTvRooms = "house_control/configure_tv_rooms"
    public static let cmdTvCommand = "house_control/tv_command"
    public static let cmdSetActiveComfortProfile = "house_control/set_active_comfort_profile"
    public static let cmdGetLedger = "house_control/get_ledger"
    public static let cmdRecordReceipt = "house_control/record_receipt"

    public static let readOnlyCommands: Set<String> = [
        cmdPing,
        cmdGetState,
        cmdSubscribe,
        cmdGetLedger,
        cmdAuditRepairs,
        cmdExportBackup,
    ]

    public struct ProtocolCompatibility: Equatable, Sendable {
        public let compatible: Bool
        public let readOnlyReason: String?
        public let serverVersion: String
        public let serverMinClient: String

        public init(compatible: Bool, readOnlyReason: String? = nil, serverVersion: String = "", serverMinClient: String = "") {
            self.compatible = compatible
            self.readOnlyReason = readOnlyReason
            self.serverVersion = serverVersion
            self.serverMinClient = serverMinClient
        }
    }

    private static func parseSemver(_ raw: String?) -> (Int, Int, Int)? {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else { return nil }
        let core = trimmed.split(separator: "-", maxSplits: 1)[0].split(separator: "+", maxSplits: 1)[0]
        let parts = core.split(separator: ".", omittingEmptySubsequences: false)
        guard !parts.isEmpty, parts.count <= 3 else { return nil }
        var nums: [Int] = []
        for p in parts {
            guard let v = Int(p), v >= 0 else { return nil }
            nums.append(v)
        }
        return (nums[0], nums.count > 1 ? nums[1] : 0, nums.count > 2 ? nums[2] : 0)
    }

    private static func compareSemver(_ a: (Int, Int, Int), _ b: (Int, Int, Int)) -> Int {
        if a.0 != b.0 { return a.0 < b.0 ? -1 : 1 }
        if a.1 != b.1 { return a.1 < b.1 ? -1 : 1 }
        if a.2 != b.2 { return a.2 < b.2 ? -1 : 1 }
        return 0
    }

    public static func checkProtocolCompatibility(
        serverVersion: String?,
        serverMinClient: String?,
        clientVersion: String = protocolVersion,
        clientMinServer: String = minClientProtocol
    ) -> ProtocolCompatibility {
        let sVerRaw = (serverVersion ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let sMinRaw = (serverMinClient ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if sVerRaw.isEmpty { return ProtocolCompatibility(compatible: true) }
        guard let sVer = parseSemver(sVerRaw) else {
            return ProtocolCompatibility(compatible: false, readOnlyReason: "Unrecognized HA Brain version (\(sVerRaw)). Update House Control.", serverVersion: sVerRaw, serverMinClient: sMinRaw)
        }
        guard let cVer = parseSemver(clientVersion) else {
            return ProtocolCompatibility(compatible: false, readOnlyReason: "Unrecognized app protocol version (\(clientVersion)).", serverVersion: sVerRaw, serverMinClient: sMinRaw)
        }
        let cMin = parseSemver(clientMinServer) ?? (0, 0, 0)
        let sMin = parseSemver(sMinRaw)
        if sVer.0 != cVer.0 {
            return ProtocolCompatibility(compatible: false, readOnlyReason: "Protocol mismatch: app v\(clientVersion) vs HA Brain v\(sVerRaw). Update the older component.", serverVersion: sVerRaw, serverMinClient: sMinRaw)
        }
        if let sMin, compareSemver(cVer, sMin) < 0 {
            return ProtocolCompatibility(compatible: false, readOnlyReason: "Update this app (v\(clientVersion)) — HA Brain v\(sVerRaw) requires v\(sMinRaw)+.", serverVersion: sVerRaw, serverMinClient: sMinRaw)
        }
        if compareSemver(sVer, cMin) < 0 {
            return ProtocolCompatibility(compatible: false, readOnlyReason: "Update Home Assistant house_control (v\(sVerRaw)) — this app requires v\(clientMinServer)+.", serverVersion: sVerRaw, serverMinClient: sMinRaw)
        }
        return ProtocolCompatibility(compatible: true, readOnlyReason: nil, serverVersion: sVerRaw, serverMinClient: sMinRaw)
    }

    public static func checkPingCompatibility(_ pingObj: JSONObject) -> ProtocolCompatibility {
        checkProtocolCompatibility(
            serverVersion: pingObj.str("protocol_version"),
            serverMinClient: pingObj.str("min_client_protocol")
        )
    }

    public static func isMutatingCommand(_ type: String) -> Bool {
        type.hasPrefix("house_control/") && !readOnlyCommands.contains(type)
    }

    public static let eventChanged = "house_control_changed"
    public static let trackedSections: Set<String> = [
        "shared_config",
        "batons",
        "appliance_claims",
        "promises",
        "thermostats",
        "light_schedules",
        "rescue_lamps",
        "energy_watch",
        "kept_quiet",
        "automation_respect",
        "wall_panels",
        "sentinel_incidents",
        "presence_state",
        "tv_rooms",
        "tv_sleep_timers",
        "surplus_arbiter",
        "pv_health",
        "timed_commands",
        "load_shedding", "comfort_profiles", "alert_calls", "home_dossier", "floorplan_meta", "attention_dismissals",
    ]
    public static let expectedCapabilities: Set<String> = [
        "promises", "thermostats", "batons", "claims", "subscribe", "light_schedules",
        "energy_watch", "emergency_safeties", "kept_quiet", "wall_panels", "sentinel",
        "portable_backup", "presence_fusion", "repairs_audit", "lux_calibration", "tv_rooms",
        "tv_sleep_timers", "mood_sync", "surplus_arbiter", "pv_health", "timed_commands",
        "load_shedding", "comfort_profiles", "event_ledger", "alert_calls", "qr_device_pairing",
        "alert_latency_trace", "home_dossier", "floorplan_meta", "attention_dismissals",
    ]

    public struct BatonEntry: Codable, Equatable, Hashable, Sendable {
        public var id: String
        public var title: String
        public var doneAtMs: Int64
        public var doneBy: String
        public var status: String
        public var snoozeUntilMs: Int64

        public init(id: String = "", title: String = "", doneAtMs: Int64 = 0, doneBy: String = "", status: String = "", snoozeUntilMs: Int64 = 0) {
            self.id = id
            self.title = title
            self.doneAtMs = doneAtMs
            self.doneBy = doneBy
            self.status = status
            self.snoozeUntilMs = snoozeUntilMs
        }
    }

    public struct ApplianceClaimEntry: Codable, Equatable, Hashable, Sendable {
        public var entityId: String
        public var applianceName: String
        public var claimedBy: String
        public var claimedAtMs: Int64

        public init(entityId: String = "", applianceName: String = "", claimedBy: String = "", claimedAtMs: Int64 = 0) {
            self.entityId = entityId
            self.applianceName = applianceName
            self.claimedBy = claimedBy
            self.claimedAtMs = claimedAtMs
        }
    }

    public struct SentinelRowSnapshot: Codable, Equatable, Hashable, Sendable {
        public var label: String
        public var value: String
        public var status: String
        public var source: String

        public init(label: String = "", value: String = "", status: String = "unknown", source: String = "") {
            self.label = label
            self.value = value
            self.status = status
            self.source = source
        }
    }

    public struct SentinelIncidentSnapshot: Codable, Equatable, Hashable, Sendable {
        public var id: String
        public var title: String
        public var status: String
        public var severity: String
        public var target: String
        public var summary: String
        public var updatedAtMs: Int64
        public var resolvedAtMs: Int64?
        public var acknowledged: Bool
        public var rows: [SentinelRowSnapshot]

        public init(
            id: String = "",
            title: String = "",
            status: String = "firing",
            severity: String = "warning",
            target: String = "",
            summary: String = "",
            updatedAtMs: Int64 = 0,
            resolvedAtMs: Int64? = nil,
            acknowledged: Bool = false,
            rows: [SentinelRowSnapshot] = []
        ) {
            self.id = id
            self.title = title
            self.status = status
            self.severity = severity
            self.target = target
            self.summary = summary
            self.updatedAtMs = updatedAtMs
            self.resolvedAtMs = resolvedAtMs
            self.acknowledged = acknowledged
            self.rows = rows
        }
    }

    public struct PresenceAreaSnapshot: Codable, Equatable, Hashable, Sendable {
        public var areaId: String
        public var areaName: String
        public var occupied: Bool
        public var confidencePct: Int
        public var mode: String
        public var occupants: [String]

        public init(
            areaId: String = "",
            areaName: String = "",
            occupied: Bool = false,
            confidencePct: Int = 0,
            mode: String = "weighted",
            occupants: [String] = []
        ) {
            self.areaId = areaId
            self.areaName = areaName
            self.occupied = occupied
            self.confidencePct = confidencePct
            self.mode = mode
            self.occupants = occupants
        }
    }

    public struct PresencePersonSnapshot: Codable, Equatable, Hashable, Sendable {
        public var personId: String
        public var personName: String
        public var areaId: String
        public var areaName: String
        public var carryKind: String
        public var confidencePct: Int

        public init(
            personId: String = "",
            personName: String = "",
            areaId: String = "",
            areaName: String = "",
            carryKind: String = "",
            confidencePct: Int = 0
        ) {
            self.personId = personId
            self.personName = personName
            self.areaId = areaId
            self.areaName = areaName
            self.carryKind = carryKind
            self.confidencePct = confidencePct
        }
    }

    public struct PresenceStateSnapshot: Codable, Equatable, Sendable {
        public var areas: [String: PresenceAreaSnapshot]
        public var people: [String: PresencePersonSnapshot]
        public var updatedAtMs: Int64

        public init(
            areas: [String: PresenceAreaSnapshot] = [:],
            people: [String: PresencePersonSnapshot] = [:],
            updatedAtMs: Int64 = 0
        ) {
            self.areas = areas
            self.people = people
            self.updatedAtMs = updatedAtMs
        }
    }

    public struct DeltaEvent: Equatable, Sendable {
        public var version: Int64
        public var updatedAtMs: Int64
        public var batonsUpdatedAtMs: Int64?
        public var claimsUpdatedAtMs: Int64?
        public var changed: [String]
        public var batons: [String: BatonEntry]?
        public var applianceClaims: [String: ApplianceClaimEntry]?
        public var sentinelIncidents: [SentinelIncidentSnapshot]?
        public var sentinelConfigured: Bool?
        public var presenceState: PresenceStateSnapshot?
        public var alertCalls: AlertCallsAndPairing.AlertCallsStateSnapshot?
        public var attentionDismissals: [String: AttentionDismissalSync.Entry]?

        public init(version: Int64 = 0, updatedAtMs: Int64 = 0, batonsUpdatedAtMs: Int64? = nil, claimsUpdatedAtMs: Int64? = nil, changed: [String] = [], batons: [String: BatonEntry]? = nil, applianceClaims: [String: ApplianceClaimEntry]? = nil, sentinelIncidents: [SentinelIncidentSnapshot]? = nil, sentinelConfigured: Bool? = nil, presenceState: PresenceStateSnapshot? = nil, alertCalls: AlertCallsAndPairing.AlertCallsStateSnapshot? = nil, attentionDismissals: [String: AttentionDismissalSync.Entry]? = nil) {
            self.version = version; self.updatedAtMs = updatedAtMs; self.batonsUpdatedAtMs = batonsUpdatedAtMs; self.claimsUpdatedAtMs = claimsUpdatedAtMs
            self.changed = changed; self.batons = batons; self.applianceClaims = applianceClaims; self.sentinelIncidents = sentinelIncidents
            self.sentinelConfigured = sentinelConfigured; self.presenceState = presenceState; self.alertCalls = alertCalls; self.attentionDismissals = attentionDismissals
        }
    }

    public struct StateSnapshot: Codable, Equatable, Sendable {
        public var version: Int64
        public var updatedAtMs: Int64
        public var batonsUpdatedAtMs: Int64?
        public var claimsUpdatedAtMs: Int64?
        public var batons: [String: BatonEntry]
        public var applianceClaims: [String: ApplianceClaimEntry]
        public var sentinelIncidents: [SentinelIncidentSnapshot]
        public var sentinelConfigured: Bool
        public var presenceState: PresenceStateSnapshot
        public var alertCalls: AlertCallsAndPairing.AlertCallsStateSnapshot
        public var attentionDismissals: [String: AttentionDismissalSync.Entry]
        public var promiseCount: Int
        public var thermostatCount: Int
        public var lightScheduleCount: Int
        public var rescueCount: Int

        public init(version: Int64 = 0, updatedAtMs: Int64 = 0, batonsUpdatedAtMs: Int64? = nil, claimsUpdatedAtMs: Int64? = nil, batons: [String: BatonEntry] = [:], applianceClaims: [String: ApplianceClaimEntry] = [:], sentinelIncidents: [SentinelIncidentSnapshot] = [], sentinelConfigured: Bool = false, presenceState: PresenceStateSnapshot = PresenceStateSnapshot(), alertCalls: AlertCallsAndPairing.AlertCallsStateSnapshot = AlertCallsAndPairing.AlertCallsStateSnapshot(), attentionDismissals: [String: AttentionDismissalSync.Entry] = [:], promiseCount: Int = 0, thermostatCount: Int = 0, lightScheduleCount: Int = 0, rescueCount: Int = 0) {
            self.version = version; self.updatedAtMs = updatedAtMs; self.batonsUpdatedAtMs = batonsUpdatedAtMs; self.claimsUpdatedAtMs = claimsUpdatedAtMs
            self.batons = batons; self.applianceClaims = applianceClaims; self.sentinelIncidents = sentinelIncidents; self.sentinelConfigured = sentinelConfigured
            self.presenceState = presenceState; self.alertCalls = alertCalls; self.attentionDismissals = attentionDismissals
            self.promiseCount = promiseCount; self.thermostatCount = thermostatCount; self.lightScheduleCount = lightScheduleCount; self.rescueCount = rescueCount
        }
    }

    public static func ackBatonPayload(
        batonId: String,
        title: String,
        done: Bool,
        actor: String,
        status: String = "done",
        snoozeUntilMs: Int64 = 0
    ) -> JSONObject {
        var obj: JSONObject = [
            "baton_id": .string(batonId),
            "title": .string(title),
            "done": .bool(done),
            "actor": .string(actor),
        ]
        if status != "done" || snoozeUntilMs > 0 {
            obj["status"] = .string(status)
            if snoozeUntilMs > 0 { obj["snooze_until_ms"] = .int(snoozeUntilMs) }
        }
        return obj
    }

    public static func claimAppliancePayload(entityId: String, applianceName: String, actor: String) -> JSONObject {
        [
            "entity_id": .string(entityId),
            "appliance_name": .string(applianceName),
            "actor": .string(actor),
        ]
    }

    public static func deletePromisePayload(promiseId: String) -> JSONObject {
        ["promise_id": .string(promiseId)]
    }

    public static func syncPromisesPayload(_ promises: [HousePromise]) -> JSONObject {
        [
            "promises": .array(promises.map { p in
                .object([
                    "id": .string(p.id),
                    "label": .string(p.label),
                    "entityId": .string(p.entityId),
                    "domain": .string(p.domain),
                    "service": .string(p.service),
                    "serviceDataJson": .string(p.serviceDataJson),
                    "triggerKind": .string(p.triggerKind),
                    "triggerAtMs": .int(p.triggerAtMs),
                    "triggerConditionEntity": .string(p.triggerConditionEntity),
                    "triggerConditionState": .string(p.triggerConditionState),
                    "notifyOnly": .bool(p.notifyOnly),
                    "createdAt": .int(p.createdAt),
                ])
            }),
        ]
    }

    public static func syncThermostatsPayload(_ thermostats: [VirtualThermostatConfig]) -> JSONObject {
        [
            "thermostats": .array(thermostats.map { vt in
                .object([
                    "id": .string(vt.id),
                    "name": .string(vt.name),
                    "switchEntityId": .string(vt.switchEntityId),
                    "tempSensorEntityId": .string(vt.tempSensorEntityId),
                    "mode": .string(vt.mode),
                    "targetTempC": .double(vt.targetTempC),
                    "hysteresisC": .double(vt.hysteresisC),
                    "enabled": .bool(vt.enabled),
                ])
            }),
        ]
    }

    public static func parsePingCapabilities(_ pingResult: JSONObject) -> Set<String> {
        let arr = pingResult.arr("capabilities")?.compactMap(\.stringValue) ?? []
        return Set(arr)
    }

    public static func parseDeltaEvent(_ obj: JSONObject) -> DeltaEvent {
        let version = obj.int64("version") ?? 0
        let updatedAtMs = obj.int64("updated_at_ms") ?? 0
        let batonsUpdatedAtMs = obj.int64("batons_updated_at_ms")
        let claimsUpdatedAtMs = obj.int64("claims_updated_at_ms")
        var seen: Set<String> = []
        var changed: [String] = []
        for s in obj.arr("changed")?.compactMap(\.stringValue) ?? [] {
            if trackedSections.contains(s), !seen.contains(s) {
                seen.insert(s)
                changed.append(s)
            }
        }
        let batons = obj.obj("batons").map(parseBatonsMap)
        let claims = obj.obj("appliance_claims").map(parseClaimsMap)
        let incidents = obj.arr("sentinel_incidents").map(parseSentinelIncidents)
        let sentinelCfg = obj.bool("sentinel_configured")
        let pState = obj.obj("presence_state").map(parsePresenceState)
        let alerts = obj.obj("alert_calls").map(AlertCallsAndPairing.parseAlertCallsState)
        let attnDismissals = obj.obj("attention_dismissals").map(AttentionDismissalSync.parseMap)
        return DeltaEvent(version: version, updatedAtMs: updatedAtMs, batonsUpdatedAtMs: batonsUpdatedAtMs, claimsUpdatedAtMs: claimsUpdatedAtMs, changed: changed, batons: batons, applianceClaims: claims, sentinelIncidents: incidents, sentinelConfigured: sentinelCfg, presenceState: pState, alertCalls: alerts, attentionDismissals: attnDismissals)
    }

    public static func parseStateSnapshot(_ obj: JSONObject) -> StateSnapshot {
        let st = obj.obj("state") ?? obj
        return StateSnapshot(
            version: st.int64("version") ?? 0,
            updatedAtMs: st.int64("updated_at_ms") ?? 0,
            batonsUpdatedAtMs: st.int64("batons_updated_at_ms"),
            claimsUpdatedAtMs: st.int64("claims_updated_at_ms"),
            batons: st.obj("batons").map(parseBatonsMap) ?? [:],
            applianceClaims: st.obj("appliance_claims").map(parseClaimsMap) ?? [:],
            sentinelIncidents: st.arr("sentinel_incidents").map(parseSentinelIncidents) ?? [],
            sentinelConfigured: st.bool("sentinel_configured") ?? false,
            presenceState: st.obj("presence_state").map(parsePresenceState) ?? PresenceStateSnapshot(),
            alertCalls: AlertCallsAndPairing.parseAlertCallsState(st.obj("alert_calls")),
            attentionDismissals: AttentionDismissalSync.parseMap(st.obj("attention_dismissals")),
            promiseCount: st.arr("promises")?.count ?? 0,
            thermostatCount: st.arr("thermostats")?.count ?? 0,
            lightScheduleCount: st.arr("light_schedules")?.count ?? 0,
            rescueCount: st.obj("rescue_lamps")?.count ?? 0
        )
    }

    public static func skipLightSchedulePayload(scheduleId: String, mode: String) -> JSONObject {
        ["schedule_id": .string(scheduleId), "mode": .string(mode)]
    }

    public static func triggerLightSchedulePayload(scheduleId: String, phase: String = "on", dryRunOnly: Bool = false) -> JSONObject {
        ["schedule_id": .string(scheduleId), "phase": .string(phase), "dry_run": .bool(dryRunOnly)]
    }

    private static func maxOptionalInt64(_ a: Int64?, _ b: Int64?) -> Int64? {
        switch (a, b) {
        case (.some(let lhs), .some(let rhs)): return max(lhs, rhs)
        case (.some(let lhs), .none): return lhs
        case (.none, .some(let rhs)): return rhs
        case (.none, .none): return nil
        }
    }

    public static func applyDelta(current: StateSnapshot, delta: DeltaEvent) -> StateSnapshot {
        StateSnapshot(
            version: max(current.version, delta.version),
            updatedAtMs: max(current.updatedAtMs, delta.updatedAtMs),
            batonsUpdatedAtMs: maxOptionalInt64(current.batonsUpdatedAtMs, delta.batonsUpdatedAtMs),
            claimsUpdatedAtMs: maxOptionalInt64(current.claimsUpdatedAtMs, delta.claimsUpdatedAtMs),
            batons: delta.batons ?? current.batons,
            applianceClaims: delta.applianceClaims ?? current.applianceClaims,
            sentinelIncidents: delta.sentinelIncidents ?? current.sentinelIncidents,
            sentinelConfigured: delta.sentinelConfigured ?? current.sentinelConfigured,
            presenceState: delta.presenceState ?? current.presenceState,
            alertCalls: delta.alertCalls ?? current.alertCalls,
            attentionDismissals: delta.attentionDismissals ?? current.attentionDismissals,
            promiseCount: current.promiseCount,
            thermostatCount: current.thermostatCount,
            lightScheduleCount: current.lightScheduleCount,
            rescueCount: current.rescueCount
        )
    }

    /// Merges a live HA Brain baton entry onto a locally-stored baton record without
    /// clobbering a strictly newer optimistic local tap or reviving a remote undo.
    public static func mergeBatonState(
        batonId: String,
        localDoneAtMs: Int64,
        localDoneBy: String,
        snapshot: StateSnapshot?
    ) -> (Int64, String) {
        guard let entry = snapshot?.batons[batonId] else { return (localDoneAtMs, localDoneBy) }
        if entry.doneAtMs > 0 && entry.doneAtMs >= localDoneAtMs {
            return (entry.doneAtMs, entry.doneBy.isEmpty ? localDoneBy : entry.doneBy)
        }
        if entry.doneAtMs == 0, let snap = snapshot, (snap.batonsUpdatedAtMs ?? snap.updatedAtMs) > localDoneAtMs {
            return (0, "")
        }
        return (localDoneAtMs, localDoneBy)
    }

    /// Merges a live HA Brain appliance-claim entry onto a locally-stored claim.
    public static func mergeApplianceClaimState(
        entityId: String,
        localClaimedBy: String,
        localClaimedAtMs: Int64,
        snapshot: StateSnapshot?
    ) -> (String, Int64) {
        guard let entry = snapshot?.applianceClaims[entityId] else { return (localClaimedBy, localClaimedAtMs) }
        if entry.claimedAtMs > 0 && entry.claimedAtMs >= localClaimedAtMs {
            return (entry.claimedBy.isEmpty ? localClaimedBy : entry.claimedBy, entry.claimedAtMs)
        }
        if entry.claimedAtMs == 0, let snap = snapshot, (snap.claimsUpdatedAtMs ?? snap.updatedAtMs) > localClaimedAtMs {
            return ("", 0)
        }
        return (localClaimedBy, localClaimedAtMs)
    }

    /// Restricted-session image path guard mirroring Android's `SafetyAndTruthHelpers.checkRestrictedHaImagePath`.
    public static func isRestrictedHaImagePathAllowed(
        _ fullOrPath: String,
        sameOrigin: Bool,
        isCameraAllowed: (String) -> Bool
    ) -> Bool {
        let lowerFull = fullOrPath.lowercased()
        if lowerFull.contains("%2e") || lowerFull.contains("..") { return false }
        let rawPath = URL(string: fullOrPath)?.standardized.path ?? fullOrPath
        if rawPath.contains("..") { return false }
        let lowered = rawPath.lowercased()
        if lowered.contains("/api/camera_proxy") {
            let parts = rawPath.split(separator: "/").map(String.init)
            guard let camId = parts.last(where: { $0.hasPrefix("camera.") }) else { return false }
            return isCameraAllowed(camId)
        }
        let blockedMarkers = ["/api/frigate/", "/api/hassio_ingress/", "/api/states", "/api/history", "/api/config"]
        if blockedMarkers.contains(where: { lowered.contains($0) }) {
            return false
        }
        if sameOrigin {
            return rawPath.hasPrefix("/api/media_player_proxy/") || rawPath.hasPrefix("/api/image_proxy/")
        }
        return true
    }

    private static func parseBatonsMap(_ obj: JSONObject) -> [String: BatonEntry] {
        var out: [String: BatonEntry] = [:]
        for (k, v) in obj {
            guard let item = v.objectValue else { continue }
            out[k] = BatonEntry(
                id: item.str("id") ?? k,
                title: item.str("title") ?? "",
                doneAtMs: item.int64("done_at_ms") ?? 0,
                doneBy: item.str("done_by") ?? "",
                status: item.str("status") ?? "",
                snoozeUntilMs: item.int64("snooze_until_ms") ?? 0
            )
        }
        return out
    }

    private static func parseClaimsMap(_ obj: JSONObject) -> [String: ApplianceClaimEntry] {
        var out: [String: ApplianceClaimEntry] = [:]
        for (k, v) in obj {
            guard let item = v.objectValue else { continue }
            out[k] = ApplianceClaimEntry(
                entityId: item.str("entity_id") ?? k,
                applianceName: item.str("appliance_name") ?? "",
                claimedBy: item.str("claimed_by") ?? "",
                claimedAtMs: item.int64("claimed_at_ms") ?? 0
            )
        }
        return out
    }

    private static func parseSentinelIncidents(_ arr: [JSONValue]) -> [SentinelIncidentSnapshot] {
        arr.compactMap { v -> SentinelIncidentSnapshot? in
            guard let item = v.objectValue, let id = item.str("id"), !id.isEmpty else { return nil }
            let rows = (item.arr("rows") ?? []).compactMap { rv -> SentinelRowSnapshot? in
                guard let ro = rv.objectValue else { return nil }
                return SentinelRowSnapshot(
                    label: ro.str("label") ?? "",
                    value: ro.str("value") ?? "",
                    status: ro.str("status") ?? "unknown",
                    source: ro.str("source") ?? ""
                )
            }
            return SentinelIncidentSnapshot(
                id: id,
                title: item.str("title") ?? "",
                status: item.str("status") ?? "firing",
                severity: item.str("severity") ?? "warning",
                target: item.str("target") ?? "",
                summary: item.str("summary") ?? "",
                updatedAtMs: item.int64("updated_at_ms") ?? 0,
                resolvedAtMs: item.int64("resolved_at_ms"),
                acknowledged: item.bool("acknowledged") ?? false,
                rows: rows
            )
        }
    }

    public static func ackSentinelIncidentPayload(incidentId: String = "", dismiss: Bool = false, clearResolved: Bool = false) -> JSONObject {
        var out: JSONObject = ["dismiss": .bool(dismiss), "clear_resolved": .bool(clearResolved)]
        if !incidentId.isEmpty { out["incident_id"] = .string(incidentId) }
        return out
    }

    private static func parsePresenceState(_ obj: JSONObject) -> PresenceStateSnapshot {
        var areas: [String: PresenceAreaSnapshot] = [:]
        if let areasObj = obj.obj("areas") {
            for (k, v) in areasObj {
                guard let item = v.objectValue else { continue }
                let aid = item.str("area_id") ?? k
                areas[aid] = PresenceAreaSnapshot(
                    areaId: aid,
                    areaName: item.str("area_name") ?? aid,
                    occupied: item.bool("occupied") ?? false,
                    confidencePct: Int(item.int64("confidence_pct") ?? 0),
                    mode: item.str("mode") ?? "weighted",
                    occupants: item.arr("occupants")?.compactMap(\.stringValue) ?? []
                )
            }
        }
        var people: [String: PresencePersonSnapshot] = [:]
        if let peopleObj = obj.obj("people") {
            for (k, v) in peopleObj {
                guard let item = v.objectValue else { continue }
                let pid = item.str("person_id") ?? k
                people[pid] = PresencePersonSnapshot(
                    personId: pid,
                    personName: item.str("person_name") ?? pid,
                    areaId: item.str("area_id") ?? "",
                    areaName: item.str("area_name") ?? "",
                    carryKind: item.str("carry_kind") ?? "",
                    confidencePct: Int(item.int64("confidence_pct") ?? 0)
                )
            }
        }
        return PresenceStateSnapshot(areas: areas, people: people, updatedAtMs: obj.int64("updated_at_ms") ?? 0)
    }

    public static func configureSentinelPayload(action: String) -> JSONObject {
        ["action": .string(action)]
    }
}
