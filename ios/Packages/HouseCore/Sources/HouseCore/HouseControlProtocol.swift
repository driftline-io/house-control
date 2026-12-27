import Foundation

/// Cross-platform `house_control` Home Assistant integration protocol constants,
/// snake_case payload builders, and delta-event parsers matching Android `:core-ha`
/// and `home-assistant/custom_components/house_control`.
public enum HouseControlProtocol {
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

    public static let eventChanged = "house_control_changed"
    public static let trackedSections: Set<String> = [
        "shared_config",
        "batons",
        "appliance_claims",
        "promises",
        "thermostats",
    ]

    public struct BatonEntry: Codable, Equatable, Hashable, Sendable {
        public var id: String
        public var title: String
        public var doneAtMs: Int64
        public var doneBy: String

        public init(id: String = "", title: String = "", doneAtMs: Int64 = 0, doneBy: String = "") {
            self.id = id
            self.title = title
            self.doneAtMs = doneAtMs
            self.doneBy = doneBy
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

    public struct DeltaEvent: Equatable, Sendable {
        public var version: Int64
        public var updatedAtMs: Int64
        public var changed: [String]
        public var batons: [String: BatonEntry]?
        public var applianceClaims: [String: ApplianceClaimEntry]?

        public init(
            version: Int64 = 0,
            updatedAtMs: Int64 = 0,
            changed: [String] = [],
            batons: [String: BatonEntry]? = nil,
            applianceClaims: [String: ApplianceClaimEntry]? = nil
        ) {
            self.version = version
            self.updatedAtMs = updatedAtMs
            self.changed = changed
            self.batons = batons
            self.applianceClaims = applianceClaims
        }
    }

    public struct StateSnapshot: Codable, Equatable, Sendable {
        public var version: Int64
        public var updatedAtMs: Int64
        public var batons: [String: BatonEntry]
        public var applianceClaims: [String: ApplianceClaimEntry]
        public var promiseCount: Int
        public var thermostatCount: Int

        public init(
            version: Int64 = 0,
            updatedAtMs: Int64 = 0,
            batons: [String: BatonEntry] = [:],
            applianceClaims: [String: ApplianceClaimEntry] = [:],
            promiseCount: Int = 0,
            thermostatCount: Int = 0
        ) {
            self.version = version
            self.updatedAtMs = updatedAtMs
            self.batons = batons
            self.applianceClaims = applianceClaims
            self.promiseCount = promiseCount
            self.thermostatCount = thermostatCount
        }
    }

    public static func ackBatonPayload(batonId: String, title: String, done: Bool, actor: String) -> JSONObject {
        [
            "baton_id": .string(batonId),
            "title": .string(title),
            "done": .bool(done),
            "actor": .string(actor),
        ]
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
        return DeltaEvent(
            version: version,
            updatedAtMs: updatedAtMs,
            changed: changed,
            batons: batons,
            applianceClaims: claims
        )
    }

    public static func parseStateSnapshot(_ obj: JSONObject) -> StateSnapshot {
        let st = obj.obj("state") ?? obj
        return StateSnapshot(
            version: st.int64("version") ?? 0,
            updatedAtMs: st.int64("updated_at_ms") ?? 0,
            batons: st.obj("batons").map(parseBatonsMap) ?? [:],
            applianceClaims: st.obj("appliance_claims").map(parseClaimsMap) ?? [:],
            promiseCount: st.arr("promises")?.count ?? 0,
            thermostatCount: st.arr("thermostats")?.count ?? 0
        )
    }

    public static func applyDelta(current: StateSnapshot, delta: DeltaEvent) -> StateSnapshot {
        StateSnapshot(
            version: max(current.version, delta.version),
            updatedAtMs: max(current.updatedAtMs, delta.updatedAtMs),
            batons: delta.batons ?? current.batons,
            applianceClaims: delta.applianceClaims ?? current.applianceClaims,
            promiseCount: current.promiseCount,
            thermostatCount: current.thermostatCount
        )
    }

    private static func parseBatonsMap(_ obj: JSONObject) -> [String: BatonEntry] {
        var out: [String: BatonEntry] = [:]
        for (k, v) in obj {
            guard let item = v.objectValue else { continue }
            out[k] = BatonEntry(
                id: item.str("id") ?? k,
                title: item.str("title") ?? "",
                doneAtMs: item.int64("done_at_ms") ?? 0,
                doneBy: item.str("done_by") ?? ""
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
}
