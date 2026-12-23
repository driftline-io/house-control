import Foundation
import Observation
import SwiftUI
import WatchConnectivity
import WatchKit
import WidgetKit
import HouseCore

enum WatchRoute: Hashable {
    case rooms
    case room(String)
    case lightDimmer(String)
    case climate
    case climateDial(String)
    case ev
    case energy
    case security
    case family
    case setup
}

struct WatchEvCardModel: Identifiable, Equatable {
    let id: String
    let name: String
    let batteryPct: Double?
    let rangeKm: Double?
    let rangeUnit: String
    let stateLabel: String
    let speedKmh: Double?
    let chargeKw: Double?
    let locked: Bool?
    let climateOn: Bool?
    let insideTempC: Double?
    let lockEntityId: String?
    let climateEntityId: String?
    let chargePortEntityId: String?
    let frunkEntityId: String?
    let trunkEntityId: String?
    let wakeEntityId: String?
}

struct WatchFamilyMember: Identifiable, Equatable {
    let id: String
    let name: String
    let locationLabel: String
    let isHome: Bool
    let isPaused: Bool
    let batteryPct: Int?
}

/// Watch-side state combining iPhone `WatchConnectivity` auto-sync with a direct `HouseCore`
/// Home Assistant WebSocket connection (works standalone over Wi-Fi/LTE even away from iPhone).
@MainActor
@Observable
final class WatchAppModel: NSObject {
    static let credentialsKey = "house_watch.credentials.v1"
    static let snapshotKey = "house_watch.snapshot.v1"
    static let doorbellKey = "house_watch.doorbell.v1"
    static let requestSyncKey = "house_watch.request_sync"

    let secrets: SecretStore
    let configStore: AppConfigStore
    let endpoints: Endpoints
    let auth: HaAuth
    let ha: HaSocket
    let widgetSnapshotStore: WidgetSnapshotStore
    private let networkObserver = NetworkChangeObserver()

    var config: AppConfig
    var haState = HaStateSnapshot()
    var snapshot: WidgetSnapshot
    var signedIn: Bool = false
    var activeEndpointLabel: String = ""
    var phoneReachable: Bool = false
    var syncedFromPhone: Bool = false
    var navPath: [WatchRoute] = []
    var toastMessage: String?
    var doorbellAlertTitle: String?
    var doorbellAlertReplies: [String] = []
    var doorbellAlertPorchId: String = ""
    var doorbellAlertAt: Date?

    private var stateTask: Task<Void, Never>?
    private var configTask: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?
    private var lastWidgetReloadAt: Date = .distantPast

    override init() {
        let secrets = KeychainSecretStore(accessGroup: HouseSharedGroup.keychainAccessGroup)
        let kv = UserDefaultsKeyValueStore(suiteName: HouseSharedGroup.suiteName)
        let http = URLSessionHTTPTransport()
        let ws = URLSessionWebSocketTransport()

        let store = AppConfigStore(store: kv)
        let endpoints = Endpoints(configStore: store, http: http)
        let auth = HaAuth(http: http, secrets: secrets, configStore: store, authScheme: Self.authScheme)
        let widgetSnapshotStore = WidgetSnapshotStore(store: kv)

        let appSupportDir = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)
            .first ?? FileManager.default.temporaryDirectory
        let cacheURL = appSupportDir.appendingPathComponent("watch-ha-cache.json")
        let ha = HaSocket(http: http, wsTransport: ws, auth: auth, endpoints: endpoints, cacheFileURL: cacheURL)

        self.secrets = secrets
        self.configStore = store
        self.endpoints = endpoints
        self.auth = auth
        self.ha = ha
        self.widgetSnapshotStore = widgetSnapshotStore
        self.config = store.current
        self.snapshot = widgetSnapshotStore.load() ?? WidgetSnapshot()
        super.init()

        startConnectivity()
        startObservers()
    }

    static var authScheme: String {
        #if DEBUG
        return "housecontrol-debug"
        #else
        return "housecontrol"
        #endif
    }

    // MARK: - Access Control (100% Parity with iPhone & Android)

    var activeAccessPolicy: UserAccessPolicy? {
        UserAccessControl.resolveActivePolicy(
            userId: haState.currentUser?.id,
            userName: haState.currentUser?.name,
            isAdmin: haState.isAdmin,
            policies: config.entities.userAccessPolicies
        )
    }

    var selfPersonId: String? {
        let uid = haState.currentUser?.id ?? ""
        let uname = haState.currentUser?.name ?? ""
        let people = EntityResolver.people(entities: haState.entities)
        if !uid.isEmpty, let byId = people.first(where: { $0.str("user_id") == uid }) {
            return byId.id
        }
        if !uname.isEmpty, let byName = people.first(where: { $0.name.caseInsensitiveCompare(uname) == .orderedSame }) {
            return byName.id
        }
        return nil
    }

    var selfPersonRole: PersonRole {
        UserAccessControl.resolvePersonRole(
            personId: selfPersonId,
            labelsOf: haState.labelsOf,
            entities: haState.entities
        )
    }

    var forcedKidMode: Bool {
        !haState.isAdmin && UserAccessControl.isForcedKidMode(selfPersonRole)
    }

    var isLockedDown: Bool {
        forcedKidMode || (!haState.isAdmin && !haState.policyReady && haState.currentUser != nil)
    }

    var isRestrictedSession: Bool {
        activeAccessPolicy != nil || isLockedDown
    }

    var visibleAreas: [Area] {
        UserAccessControl.filterAreas(haState.areas, policy: activeAccessPolicy)
    }

    var unitPrefs: ResolvedUnitPrefs {
        ResolvedUnitPrefs.resolve(config: config, haUnitSystem: haState.homeUnitSystem)
    }

    var visibleEntities: [String: Entity] {
        let base = DomainHelpers.visibleEntities(
            haState.entities,
            hiddenIds: haState.hiddenIds,
            excludedIds: Set(config.entities.excludedEntities)
        )
        return UserAccessControl.filterEntities(base, areaOf: haState.areaOf, policy: activeAccessPolicy)
    }

    func isTabAllowed(_ name: String) -> Bool {
        UserAccessControl.isTabNameAllowed(name, policy: activeAccessPolicy)
    }

    // MARK: - Resolved Watch Domain Data

    var homeName: String {
        let liveName = EntityResolver.homeName(config: config, entities: haState.entities)
        return liveName == "Home Console" && !snapshot.homeName.isEmpty ? snapshot.homeName : liveName
    }

    var indoorTempC: Double? {
        let temps = houseClimates.compactMap { c -> Double? in
            guard let raw = c.double("current_temperature") else { return nil }
            let unit = c.str("temperature_unit") ?? c.str("unit_of_measurement")
            return HouseUnits.tempToC(raw, entityUnit: unit, haDefaultIsF: ClimateIntelligence.climateEntityIsFahrenheit(c, haDefaultIsF: haState.homeUnitSystem.isFahrenheit))
        }
        return temps.isEmpty ? snapshot.indoorTempC : temps.reduce(0, +) / Double(temps.count)
    }

    var outdoorTempC: Double? {
        EntityResolver.currentWeatherTempC(config: config, entities: haState.entities, haIsFahrenheit: haState.homeUnitSystem.isFahrenheit) ?? snapshot.weatherTempC
    }

    var areaSummaries: [AreaSummary] {
        DomainHelpers.areaSummaries(
            config: config,
            entities: visibleEntities,
            areas: visibleAreas,
            areaOf: haState.areaOf
        )
        .filter { $0.lights > 0 || $0.covers > 0 || $0.climatesActive > 0 || !switchesInArea($0.area.id).isEmpty }
        .sorted { lhs, rhs in
            let lAct = (lhs.lightsOn > 0 || lhs.climatesActive > 0) ? 0 : 1
            let rAct = (rhs.lightsOn > 0 || rhs.climatesActive > 0) ? 0 : 1
            if lAct != rAct { return lAct < rAct }
            return lhs.area.name.lowercased() < rhs.area.name.lowercased()
        }
    }

    func lightsInArea(_ areaId: String) -> [Entity] {
        visibleEntities.values
            .filter { haState.areaOf[$0.id] == areaId && $0.domain == "light" && $0.attrs["entity_id"] == nil && $0.available }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    func coversInArea(_ areaId: String) -> [Entity] {
        visibleEntities.values
            .filter { haState.areaOf[$0.id] == areaId && $0.domain == "cover" && !EntityResolver.isEvEntity(config: config, entityId: $0.id) && $0.available }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    func climatesInArea(_ areaId: String) -> [Entity] {
        visibleEntities.values
            .filter { haState.areaOf[$0.id] == areaId && $0.domain == "climate" && !EntityResolver.isEvEntity(config: config, entityId: $0.id) && $0.id != config.entities.poolHeater && $0.available }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    func switchesInArea(_ areaId: String) -> [Entity] {
        visibleEntities.values
            .filter { haState.areaOf[$0.id] == areaId && ($0.domain == "switch" || $0.domain == "fan") && !EntityResolver.isEvEntity(config: config, entityId: $0.id) && $0.available }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    var allLitLightIds: [String] {
        visibleEntities.values
            .filter { $0.domain == "light" && $0.attrs["entity_id"] == nil && $0.available && $0.isOn }
            .map(\.id)
    }

    var houseClimates: [Entity] {
        visibleEntities.values
            .filter { $0.domain == "climate" && !EntityResolver.isEvEntity(config: config, entityId: $0.id) && $0.id != config.entities.poolHeater && $0.available }
            .sorted { lhs, rhs in
                let la = lhs.state != "off" ? 0 : 1
                let ra = rhs.state != "off" ? 0 : 1
                if la != ra { return la < ra }
                return lhs.name.lowercased() < rhs.name.lowercased()
            }
    }

    var energySnapshot: EnergySnapshot {
        EnergySnapshot.from(config: config, entities: visibleEntities)
    }

    var isFreePower: Bool {
        if isRestrictedSession { return false }
        let e = energySnapshot
        let surplus = e.solarKw.flatMap { s in e.loadKw.map { s > $0 + 0.15 } } ?? false
        let exporting = (e.exportKw ?? 0.0) > 0.1
        let fullSolar = (e.soc ?? 0.0) >= 95.0 && (e.solarKw ?? 0.0) > 0.3
        return surplus || exporting || fullSolar || snapshot.freePower
    }

    var vehicles: [WatchEvCardModel] {
        guard !isRestrictedSession else { return [] }
        let entities = visibleEntities
        return config.entities.resolvedEvs().enumerated().compactMap { idx, ev in
            let bat = ev.batteryLevel.nilIfBlank.flatMap { entities[$0] }.flatMap { $0.available ? Double($0.state) : nil }
            let rngEnt = ev.range.nilIfBlank.flatMap { entities[$0] }
            let rng = rngEnt.flatMap { $0.available ? Double($0.state) : nil }
            if bat == nil && rng == nil && ev.lock.isBlank && ev.climate.isBlank { return nil }
            let rngUnit = rngEnt?.str("unit_of_measurement")?.nilIfBlank ?? (unitPrefs.isImperialDistance ? "mi" : "km")
            let rawPref = ev.prefix.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            let pref = rawPref.isEmpty ? "" : (rawPref.hasSuffix("_") ? rawPref : "\(rawPref)_")
            func findByPrefix(_ domains: Set<String>, keywords: [String]) -> String? {
                guard !pref.isEmpty else { return nil }
                return entities.values.first { e in
                    domains.contains(e.domain) &&
                        e.slug.lowercased().hasPrefix(pref) &&
                        keywords.contains(where: { e.slug.lowercased().contains($0) })
                }?.id
            }

            let speed = EntityResolver.evSpeedKmh(ev, entities: entities)
            let chStr = ev.charging.nilIfBlank.flatMap { entities[$0]?.state.lowercased() } ?? ""
            let stateLabel: String = {
                if (speed ?? 0.0) > EntityResolver.evDrivingSpeedKmh { return "Driving" }
                if chStr == "on" || chStr == "charging" { return "Charging" }
                return "Parked"
            }()
            let pwrKw: Double? = ev.power.nilIfBlank.flatMap { id -> Double? in
                guard let e = entities[id], e.available, let v = Double(e.state) else { return nil }
                return e.str("unit_of_measurement")?.lowercased() == "w" ? v / 1000.0 : v
            }
            let lockId = ev.lock.nilIfBlank ?? findByPrefix(["lock"], keywords: ["lock", "door"])
            let climateId = ev.climate.nilIfBlank ?? findByPrefix(["climate"], keywords: ["climate", "hvac"])
            let chargePortId = findByPrefix(["cover", "switch", "button", "lock"], keywords: ["charge_port", "charge_flap", "charger_door"])
            let frunkId = findByPrefix(["cover", "button"], keywords: ["frunk", "front_trunk"])
            let trunkId = findByPrefix(["cover", "button"], keywords: ["trunk", "boot", "rear_trunk"])
            let wakeId = findByPrefix(["button"], keywords: ["wake"])
            let insideT = ev.insideTemp.nilIfBlank.flatMap { entities[$0] }.flatMap { Double($0.state) }
                ?? climateId.flatMap { entities[$0]?.double("current_temperature") }

            return WatchEvCardModel(
                id: ev.prefix.nilIfBlank ?? "ev_\(idx)",
                name: ev.name.nilIfBlank ?? "EV \(idx + 1)",
                batteryPct: bat,
                rangeKm: rng,
                rangeUnit: rngUnit,
                stateLabel: stateLabel,
                speedKmh: speed,
                chargeKw: pwrKw,
                locked: lockId.flatMap { entities[$0]?.state == "locked" },
                climateOn: climateId.flatMap { entities[$0].map { $0.available && $0.state != "off" } },
                insideTempC: insideT,
                lockEntityId: lockId,
                climateEntityId: climateId,
                chargePortEntityId: chargePortId,
                frunkEntityId: frunkId,
                trunkEntityId: trunkId,
                wakeEntityId: wakeId
            )
        }
    }

    var locks: [Entity] {
        visibleEntities.values
            .filter { $0.domain == "lock" && !EntityResolver.isEvEntity(config: config, entityId: $0.id) }
            .sorted { lhs, rhs in
                let lf = lhs.id.lowercased().contains("front") ? 0 : 1
                let rf = rhs.id.lowercased().contains("front") ? 0 : 1
                if lf != rf { return lf < rf }
                return lhs.name.lowercased() < rhs.name.lowercased()
            }
    }

    var primaryAlarm: Entity? {
        EntityResolver.primaryAlarm(entities: visibleEntities)
    }

    var openDoorsAndWindows: [Entity] {
        let classes: Set<String> = ["door", "window", "garage_door", "opening"]
        return visibleEntities.values
            .filter { e in
                e.domain == "binary_sensor" && e.available && e.isOn &&
                    !EntityResolver.isEvEntity(config: config, entityId: e.id) &&
                    classes.contains(e.str("device_class")?.lowercased() ?? "")
            }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    var activeSecurityAlerts: [Entity] {
        let classes: Set<String> = ["motion", "occupancy", "smoke", "gas", "carbon_monoxide", "moisture", "safety"]
        return Array(
            visibleEntities.values
                .filter { e in
                    e.domain == "binary_sensor" && e.available && e.isOn &&
                        !EntityResolver.isEvEntity(config: config, entityId: e.id) &&
                        classes.contains(e.str("device_class")?.lowercased() ?? "")
                }
                .sorted { $0.lastChanged > $1.lastChanged }
                .prefix(6)
        )
    }

    var scenes: [Entity] {
        Array(
            visibleEntities.values
                .filter { $0.domain == "scene" && $0.available }
                .sorted { $0.name.lowercased() < $1.name.lowercased() }
                .prefix(10)
        )
    }

    var activeTimers: [(id: String, label: String, remaining: String)] {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        var out: [(String, String, String)] = []
        for t in config.entities.sharedTimers {
            let rem = (t.endEpochMs - nowMs) / 1000
            if rem > 0 {
                let mins = rem / 60
                let secs = rem % 60
                out.append((t.id, t.label.isEmpty ? "Timer" : t.label, mins > 0 ? "\(mins)m \(secs)s" : "\(secs)s"))
            }
        }
        for e in haState.entities.values where e.domain == "timer" && e.state == "active" {
            out.append((e.id, e.name, e.str("remaining") ?? "Active"))
        }
        return out
    }

    var familyMembers: [WatchFamilyMember] {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let hidden = Set(config.entities.familyLocator.hiddenPersonIds)
        let paused = config.entities.familyLocator.pausedMembers
        return EntityResolver.people(entities: haState.entities)
            .filter { !hidden.contains($0.id) }
            .map { p in
                let src = p.str("source")
                let pauseUntil = max(paused[p.id] ?? 0, src.flatMap { paused[$0] } ?? 0)
                let isPaused = pauseUntil > nowMs
                let home = !isPaused && p.state.caseInsensitiveCompare("home") == .orderedSame
                let label: String = {
                    if isPaused { return "Location paused" }
                    if home { return "Home" }
                    if p.state.caseInsensitiveCompare("not_home") == .orderedSame { return "Away" }
                    return p.state.replacingOccurrences(of: "_", with: " ").capitalized
                }()
                let bat = findBattery(for: p)
                return WatchFamilyMember(
                    id: p.id,
                    name: p.name,
                    locationLabel: label,
                    isHome: home,
                    isPaused: isPaused,
                    batteryPct: bat
                )
            }
            .sorted { lhs, rhs in
                if lhs.isHome != rhs.isHome { return lhs.isHome }
                return lhs.name.lowercased() < rhs.name.lowercased()
            }
    }

    private func findBattery(for person: Entity) -> Int? {
        if let src = person.str("source"), let bat = haState.entities[src]?.int("battery_level") {
            return bat
        }
        let token = person.slug.lowercased().split(separator: "_").first.map(String.init) ?? ""
        guard token.count >= 2 else { return nil }
        return haState.entities.values.first { e in
            e.domain == "sensor" && e.available &&
                e.str("device_class") == "battery" &&
                e.slug.lowercased().contains(token)
        }.flatMap { Double($0.state) }.map { Int($0.rounded()) }
    }

    static func coverRequiresHoldToOpen(_ cover: Entity) -> Bool {
        let dc = cover.str("device_class")?.lowercased() ?? ""
        if ["garage", "gate", "door"].contains(dc) { return true }
        let text = "\(cover.id.lowercased()) \(cover.name.lowercased())"
        return ["garage", "gate", "door", "entry", "driveway", "roller"].contains { text.contains($0) }
    }

    // MARK: - Actions & Feedback

    func showToast(_ msg: String) {
        toastTask?.cancel()
        toastMessage = msg
        toastTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 2_200_000_000)
            guard !Task.isCancelled else { return }
            self?.toastMessage = nil
        }
    }

    func callService(domain: String, service: String, entityIds: [String], data: JSONObject = [:], successToast: String? = nil) {
        Task {
            do {
                try await ha.callService(domain: domain, service: service, entityIds: entityIds, data: data)
                if let successToast { showToast(successToast) }
            } catch {
                WKInterfaceDevice.current().play(.failure)
                showToast(error.localizedDescription)
            }
        }
    }

    func runAssist(_ text: String) async -> AssistResult {
        do {
            let res = try await ha.runAssist(text: text)
            WKInterfaceDevice.current().play(res.success ? .success : .failure)
            return res
        } catch {
            WKInterfaceDevice.current().play(.failure)
            return AssistResult(speech: error.localizedDescription, success: false)
        }
    }

    func saveManualLogin(url: String, token: String) async -> Result<String, Error> {
        let cleanUrl = AppConfig.normalizeUrl(url, defaultHttps: !Endpoints.isLocalAddress(url))
        let test = await auth.testConnection(baseURL: cleanUrl, token: token)
        if case .success(let locName) = test {
            let isLocal = Endpoints.isLocalAddress(cleanUrl)
            configStore.update { cfg in
                if !locName.isEmpty && cfg.homeName.isEmpty { cfg.homeName = locName }
                if isLocal { cfg.haLocalUrl = cleanUrl } else { cfg.haRemoteUrl = cleanUrl }
                cfg.authMode = AppConfig.authToken
                cfg.setupComplete = true
            }
            await auth.saveLongLivedToken(token)
            signedIn = true
            syncedFromPhone = false
            await endpoints.reset()
            await ha.start()
            await ha.reconnect()
            WKInterfaceDevice.current().play(.success)
        }
        return test
    }

    func signOut() async {
        guard !forcedKidMode else { return }
        await ha.clearAllLocalData()
        await auth.signOut()
        configStore.clearHouseholdDataOnSignOut()
        widgetSnapshotStore.clear()
        WidgetCenter.shared.reloadAllTimelines()
        signedIn = false
        syncedFromPhone = false
        navPath = []
        showToast("Signed out")
    }

    func requestSyncFromPhone() {
        guard WCSession.isSupported() else {
            showToast("Watch sync unavailable")
            return
        }
        let session = WCSession.default
        if !session.receivedApplicationContext.isEmpty {
            let ctx = session.receivedApplicationContext
            applyIncomingData(
                credData: ctx[Self.credentialsKey] as? Data,
                snapData: ctx[Self.snapshotKey] as? Data
            )
        }
        if session.isReachable {
            session.sendMessage([Self.requestSyncKey: true], replyHandler: { _ in
                Task { @MainActor [weak self] in
                    self?.showToast("Requested sync from iPhone")
                }
            }, errorHandler: { _ in
                Task { @MainActor [weak self] in
                    self?.showToast("Open House Console on iPhone")
                }
            })
        } else {
            showToast("Open House Console on iPhone to sync")
        }
    }

    func handleOpenURL(_ url: URL) {
        guard signedIn else { return }
        if !haState.isAdmin && haState.currentUser != nil && !haState.policyReady {
            navPath = []
            return
        }
        let dest = (url.pathComponents.dropFirst().first ?? url.host ?? "").lowercased()
        switch dest {
        case "energy":
            navPath = (!isRestrictedSession && isTabAllowed("Energy")) ? [.energy] : []
        case "ev", "vehicles":
            navPath = (!isRestrictedSession && isTabAllowed("Vehicles")) ? [.ev] : []
        case "rooms":
            navPath = isTabAllowed("Areas") ? [.rooms] : []
        case "climate":
            navPath = isTabAllowed("Climate") ? [.climate] : []
        case "security":
            navPath = (!isRestrictedSession && isTabAllowed("Security")) ? [.security] : []
        case "family":
            navPath = isTabAllowed("Family") ? [.family] : []
        default:
            navPath = []
        }
    }

    // MARK: - Observers & WatchConnectivity

    private func startConnectivity() {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        session.delegate = self
        session.activate()
    }

    private func startObservers() {
        networkObserver.start { [endpoints, ha, auth, configStore] available in
            Task {
                await endpoints.reset()
                if available, await auth.signedIn, configStore.current.hasHaUrl {
                    await ha.reconnect()
                }
            }
        }

        configTask = Task { [weak self] in
            guard let self else { return }
            for await cfg in configStore.updates() {
                self.config = cfg
            }
        }

        stateTask = Task { [weak self] in
            guard let self else { return }
            self.signedIn = await auth.signedIn
            if self.signedIn && self.config.hasHaUrl {
                await ha.start()
            } else {
                self.requestSyncFromPhone()
            }
            for await snap in await ha.stateUpdates() {
                self.haState = snap
                if let shared = snap.remoteSharedConfig {
                    _ = self.configStore.applySharedConfig(shared)
                }
                await self.ha.updateAccessContext(
                    policies: self.config.entities.userAccessPolicies,
                    personRole: self.selfPersonRole
                )
                self.updateWatchWidgets(isOnline: snap.link == .online)
                if snap.link == .online {
                    self.activeEndpointLabel = await self.endpoints.ha()
                }
            }
        }
    }

    private func updateWatchWidgets(isOnline: Bool) {
        let built = WidgetSnapshotBuilder.build(
            config: config,
            entities: visibleEntities,
            areas: Dictionary(uniqueKeysWithValues: visibleAreas.map { ($0.id, $0) }),
            areaOf: haState.areaOf,
            hiddenIds: haState.hiddenIds,
            isOnline: isOnline,
            isRestricted: isRestrictedSession,
            haUnitSystem: haState.homeUnitSystem
        )
        snapshot = built
        widgetSnapshotStore.save(built)
        let now = Date()
        if now.timeIntervalSince(lastWidgetReloadAt) >= 20.0 {
            lastWidgetReloadAt = now
            WidgetCenter.shared.reloadAllTimelines()
        }
    }

    func dismissDoorbellAlert() {
        doorbellAlertTitle = nil
        doorbellAlertReplies = []
        doorbellAlertAt = nil
    }

    func sendDoorbellQuickReply(_ text: String) {
        guard !isRestrictedSession else {
            showToast("Restricted")
            return
        }
        let clean = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        let ents = visibleEntities
        Task {
            if let scriptId = EntityResolver.doorbellReplyScript(config: config, entities: ents) {
                try? await ha.callService(domain: "script", service: "turn_on", entityId: scriptId, data: ["variables": .object(["message": .string(clean)])])
            } else if let speaker = EntityResolver.doorbellSpeaker(config: config, entities: ents) {
                let tts = EntityResolver.primaryTtsEntity(entities: ents)?.id
                try? await ha.speakTts(speakerIds: [speaker.id], message: clean, ttsEntityId: tts)
            } else if let bcast = EntityResolver.broadcastScript(config: config, entities: ents) {
                try? await ha.callService(domain: "script", service: "turn_on", entityId: bcast, data: ["variables": .object(["message": .string(clean)])])
            }
            WKInterfaceDevice.current().play(.success)
            showToast("Replied")
        }
    }

    private func applyIncomingData(credData: Data?, snapData: Data?, doorbellPayload: [String: Any]? = nil) {
        if let db = doorbellPayload,
           let tsMs = db["ts"] as? Int64 {
            let ageSec = Date().timeIntervalSince1970 - Double(tsMs) / 1000.0
            if ageSec < 120.0 {
                doorbellAlertTitle = (db["cameraName"] as? String) ?? "Doorbell"
                doorbellAlertReplies = (db["quickReplies"] as? [String]) ?? []
                doorbellAlertPorchId = (db["porchLightId"] as? String) ?? ""
                doorbellAlertAt = Date()
                WKInterfaceDevice.current().play(.notification)
            }
        }
        if let snapData,
           let incomingSnap = try? JSONDecoder().decode(WidgetSnapshot.self, from: snapData) {
            if incomingSnap.updatedAtMs >= snapshot.updatedAtMs {
                snapshot = incomingSnap
                widgetSnapshotStore.save(incomingSnap)
                WidgetCenter.shared.reloadAllTimelines()
            }
        }
        if let credData,
           let payload = try? JSONDecoder().decode(WatchCredentialPayload.self, from: credData) {
            Task {
                if payload.signedOut {
                    await ha.clearAllLocalData()
                    _ = await auth.importFromWatchSync(payload, configStore: configStore)
                    widgetSnapshotStore.clear()
                    WidgetCenter.shared.reloadAllTimelines()
                    signedIn = false
                    syncedFromPhone = false
                    navPath = []
                    return
                }
                let ok = await auth.importFromWatchSync(payload, configStore: configStore)
                if ok {
                    signedIn = true
                    syncedFromPhone = true
                    await endpoints.reset()
                    await ha.start()
                    await ha.reconnect()
                    WKInterfaceDevice.current().play(.success)
                    showToast("Synced from iPhone")
                }
            }
        }
    }
}

extension WatchAppModel: WCSessionDelegate {
    nonisolated func session(
        _ session: WCSession,
        activationDidCompleteWith activationState: WCSessionActivationState,
        error: Error?
    ) {
        let reachable = session.isReachable
        let ctx = session.receivedApplicationContext
        let credData = ctx[Self.credentialsKey] as? Data
        let snapData = ctx[Self.snapshotKey] as? Data
        Task { @MainActor [weak self] in
            guard let self else { return }
            self.phoneReachable = reachable
            if credData != nil || snapData != nil || ctx[Self.doorbellKey] != nil {
                self.applyIncomingData(credData: credData, snapData: snapData, doorbellPayload: ctx[Self.doorbellKey] as? [String: Any])
            }
        }
    }

    nonisolated func sessionReachabilityDidChange(_ session: WCSession) {
        let reachable = session.isReachable
        Task { @MainActor [weak self] in
            self?.phoneReachable = reachable
        }
    }

    nonisolated func session(_ session: WCSession, didReceiveApplicationContext applicationContext: [String: Any]) {
        let credData = applicationContext[Self.credentialsKey] as? Data
        let snapData = applicationContext[Self.snapshotKey] as? Data
        let db = applicationContext[Self.doorbellKey] as? [String: Any]
        Task { @MainActor [weak self] in
            self?.applyIncomingData(credData: credData, snapData: snapData, doorbellPayload: db)
        }
    }

    nonisolated func session(_ session: WCSession, didReceiveMessage message: [String: Any]) {
        let credData = message[Self.credentialsKey] as? Data
        let snapData = message[Self.snapshotKey] as? Data
        let db = message[Self.doorbellKey] as? [String: Any]
        Task { @MainActor [weak self] in
            self?.applyIncomingData(credData: credData, snapData: snapData, doorbellPayload: db)
        }
    }
}
