import Foundation

public enum HaLinkState: String, Equatable, Sendable {
    case offline
    case connecting
    case online
}

public enum HaSocketError: Error, LocalizedError, Sendable {
    case notConnected
    case timeout
    case refused(String)
    case httpError(Int, String)
    case adminRequired
    case accessDenied(String)
    case invalidURL(String)

    public var errorDescription: String? {
        switch self {
        case .notConnected: return "Not connected to Home Assistant"
        case .timeout: return "Home Assistant command timed out"
        case .refused(let msg): return msg
        case .httpError(let code, let detail): return detail.isEmpty ? "HTTP \(code)" : "HTTP \(code): \(detail)"
        case .adminRequired: return "Only Home Assistant admins can edit household configuration"
        case .accessDenied(let msg): return msg
        case .invalidURL(let url): return "Invalid URL: \(url)"
        }
    }
}

/// Immutable snapshot published to observers (e.g. SwiftUI `@Observable` app state) whenever HA state changes.
public struct HaStateSnapshot: Equatable, Sendable {
    public var link: HaLinkState
    public var entities: [String: Entity]
    public var areas: [Area]
    public var areaOf: [String: String]
    public var deviceOf: [String: HaDevice]
    public var platformOf: [String: String]
    public var hiddenIds: Set<String>
    public var labelsOf: [String: Set<String>]
    public var currentUser: HaUser?
    public var isAdmin: Bool
    public var remoteSharedConfig: SharedHomeConfig?
    public var remoteConfigChecked: Bool
    public var brainLog: [BrainLogEntry]
    public var familyMessages: [FamilyMessage]
    public var notifyServices: Set<String>
    public var policyReady: Bool
    public var haBrainActive: Bool
    public var protocolReadOnlyReason: String?
    public var haBrainState: HouseControlProtocol.StateSnapshot?
    public var homeTimeZoneId: String
    public var homeUnitSystem: HaUnitSystem

    public var homeTimeZone: TimeZone {
        homeTimeZoneId.nilIfBlank.flatMap(TimeZone.init(identifier:)) ?? .current
    }

    public init(
        link: HaLinkState = .offline,
        entities: [String: Entity] = [:],
        areas: [Area] = [],
        areaOf: [String: String] = [:],
        deviceOf: [String: HaDevice] = [:],
        platformOf: [String: String] = [:],
        hiddenIds: Set<String> = [],
        labelsOf: [String: Set<String>] = [:],
        currentUser: HaUser? = nil,
        isAdmin: Bool = false,
        remoteSharedConfig: SharedHomeConfig? = nil,
        remoteConfigChecked: Bool = false,
        brainLog: [BrainLogEntry] = [],
        familyMessages: [FamilyMessage] = [],
        notifyServices: Set<String> = [],
        policyReady: Bool = false,
        haBrainActive: Bool = false,
        protocolReadOnlyReason: String? = nil,
        haBrainState: HouseControlProtocol.StateSnapshot? = nil,
        homeTimeZoneId: String = TimeZone.current.identifier,
        homeUnitSystem: HaUnitSystem = .metric
    ) {
        self.link = link
        self.entities = entities
        self.areas = areas
        self.areaOf = areaOf
        self.deviceOf = deviceOf
        self.platformOf = platformOf
        self.hiddenIds = hiddenIds
        self.labelsOf = labelsOf
        self.currentUser = currentUser
        self.isAdmin = isAdmin
        self.remoteSharedConfig = remoteSharedConfig
        self.remoteConfigChecked = remoteConfigChecked
        self.brainLog = brainLog
        self.familyMessages = familyMessages
        self.notifyServices = notifyServices
        self.policyReady = policyReady
        self.haBrainActive = haBrainActive
        self.protocolReadOnlyReason = protocolReadOnlyReason
        self.haBrainState = haBrainState
        self.homeTimeZoneId = homeTimeZoneId
        self.homeUnitSystem = homeUnitSystem
    }
}

/// The single connection to Home Assistant's WebSocket and REST APIs.
/// Maintains compressed entity deltas, registries, shared household config, intercom events, and service calls.
public actor HaSocket {
    public static let hiddenDisplayDomains: Set<String> = [
        "media_player", "light", "climate", "cover", "vacuum", "automation",
        "camera", "scene", "script", "switch", "fan", "lock", "todo", "tts",
    ]

    private let http: HAHTTPTransport
    private let wsTransport: HAWebSocketTransport
    private let auth: HaAuth
    private let endpoints: Endpoints
    private let cacheFileURL: URL?

    public private(set) var snapshot = HaStateSnapshot()

    private var stateContinuations: [UUID: AsyncStream<HaStateSnapshot>.Continuation] = [:]
    private var intercomContinuations: [UUID: AsyncStream<IntercomEvent>.Continuation] = [:]
    private var serviceCallContinuations: [UUID: AsyncStream<ServiceCallEvent>.Continuation] = [:]

    private var nextId: Int = 1
    private var pending: [Int: CheckedContinuation<JSONValue, Error>] = [:]
    private var eventSubs: [Int: @Sendable (JSONObject) -> Void] = [:]
    private var activeConnection: HAWebSocketConnection?
    private var entitySubId: Int = -1
    private var replaceEntitiesOnNext = false

    private var loopTask: Task<Void, Never>?
    private var setupTask: Task<Void, Never>?
    private var setupSubtasks: [Task<Void, Never>] = []
    private var saveTask: Task<Void, Never>?
    private var entityBroadcastTask: Task<Void, Never>?
    private var lastEntityBroadcastMs: Int64 = 0
    private var backoffTask: Task<Void, Never>?
    private var cachedAppConfig: AppConfig = AppConfig()
    private var sharedConfigLoaded: Bool = false

    public struct NvrClipsLoadResult: Sendable {
        public let clips: [NvrEventClip]
        public let error: String?
        public let hadSuccessfulSource: Bool

        public init(clips: [NvrEventClip], error: String? = nil, hadSuccessfulSource: Bool = false) {
            self.clips = clips
            self.error = error
            self.hadSuccessfulSource = hadSuccessfulSource
        }
    }

    private var capabilitiesCache: [String: (Int64, [String])] = [:]
    private var webrtcClientConfigCache: [String: (Int64, String)] = [:]
    private var nvrClipCache: [String: (loadedAtMs: Int64, ttlMs: Int64, clips: [NvrEventClip])] = [:]
    private var activePolicy: UserAccessPolicy?
    private var forcedChildSession: Bool = false
    private var lastAccessContextUserId: String?
    private var lastAccessContextIsAdmin: Bool = false
    private var lastAccessContextPolicies: [UserAccessPolicy] = []
    private var lastAccessContextRole: PersonRole?

    public init(
        http: HAHTTPTransport = URLSessionHTTPTransport(),
        wsTransport: HAWebSocketTransport,
        auth: HaAuth,
        endpoints: Endpoints,
        cacheFileURL: URL? = nil
    ) {
        self.http = http
        self.wsTransport = wsTransport
        self.auth = auth
        self.endpoints = endpoints
        self.cacheFileURL = cacheFileURL
        if let cacheFileURL, let restored = Self.loadCacheSync(from: cacheFileURL) {
            self.snapshot = restored
        }
    }

    // MARK: - Reactive Streams

    public func stateUpdates() -> AsyncStream<HaStateSnapshot> {
        let id = UUID()
        let current = snapshot
        return AsyncStream { continuation in
            stateContinuations[id] = continuation
            continuation.yield(current)
            continuation.onTermination = { [weak self] _ in
                Task { await self?.removeStateContinuation(id) }
            }
        }
    }

    public func intercomEvents() -> AsyncStream<IntercomEvent> {
        let id = UUID()
        return AsyncStream { continuation in
            intercomContinuations[id] = continuation
            continuation.onTermination = { [weak self] _ in
                Task { await self?.removeIntercomContinuation(id) }
            }
        }
    }

    public func serviceCallEvents() -> AsyncStream<ServiceCallEvent> {
        let id = UUID()
        return AsyncStream { continuation in
            serviceCallContinuations[id] = continuation
            continuation.onTermination = { [weak self] _ in
                Task { await self?.removeServiceCallContinuation(id) }
            }
        }
    }

    private func removeStateContinuation(_ id: UUID) { stateContinuations.removeValue(forKey: id) }
    private func removeIntercomContinuation(_ id: UUID) { intercomContinuations.removeValue(forKey: id) }
    private func removeServiceCallContinuation(_ id: UUID) { serviceCallContinuations.removeValue(forKey: id) }

    private func broadcastState() {
        entityBroadcastTask?.cancel()
        entityBroadcastTask = nil
        lastEntityBroadcastMs = Self.nowMs()
        let current = snapshot
        for c in stateContinuations.values {
            c.yield(current)
        }
    }

    /// Leading-edge + 150ms trailing coalescer for `subscribe_entities` bursts so rapid
    /// telemetry updates (power meters, UniFi sensors) emit once per burst while single
    /// state changes and initial snapshots still update with 0ms latency.
    private func broadcastEntityDeltaCoalesced(immediate: Bool) {
        let now = Self.nowMs()
        if immediate || (entityBroadcastTask == nil && now - lastEntityBroadcastMs >= 150) {
            broadcastState()
            return
        }
        if entityBroadcastTask != nil { return }
        let remainingMs = UInt64(max(15, 150 - (now - lastEntityBroadcastMs)))
        entityBroadcastTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: remainingMs * 1_000_000)
            guard !Task.isCancelled, let self else { return }
            await self.flushCoalescedEntityBroadcast()
        }
    }

    private func flushCoalescedEntityBroadcast() {
        entityBroadcastTask = nil
        lastEntityBroadcastMs = Self.nowMs()
        let current = snapshot
        for c in stateContinuations.values {
            c.yield(current)
        }
    }

    private func broadcastIntercom(_ ev: IntercomEvent) {
        for c in intercomContinuations.values {
            c.yield(ev)
        }
    }

    private func emitCall(
        domain: String,
        service: String,
        entityIds: [String],
        data: JSONObject,
        preStates: [String: Entity?] = [:]
    ) {
        guard !entityIds.isEmpty else { return }
        let now = Self.nowMs()
        let toggleDomains: Set<String> = ["light", "switch", "fan", "climate", "input_boolean"]
        if service == "toggle", toggleDomains.contains(domain) {
            var turnOffIds: [String] = []
            var turnOnIds: [String] = []
            for id in entityIds {
                guard let pre = preStates[id] ?? nil else { continue }
                let wasOn = pre.isOn || (domain == "climate" && pre.state != "off")
                if wasOn { turnOffIds.append(id) } else { turnOnIds.append(id) }
            }
            if !turnOffIds.isEmpty {
                let ev = ServiceCallEvent(domain: domain, service: "turn_off", entityIds: turnOffIds, data: [:], ts: now)
                for c in serviceCallContinuations.values { c.yield(ev) }
            }
            if !turnOnIds.isEmpty {
                let ev = ServiceCallEvent(domain: domain, service: "turn_on", entityIds: turnOnIds, data: [:], ts: now)
                for c in serviceCallContinuations.values { c.yield(ev) }
            }
            return
        }
        let filteredIds: [String]
        if domain == "light" && service == "turn_on" && data["brightness_pct"] != nil {
            filteredIds = entityIds.filter { (preStates[$0] ?? nil)?.isOn != true }
        } else {
            filteredIds = entityIds
        }
        if !filteredIds.isEmpty {
            let ev = ServiceCallEvent(domain: domain, service: service, entityIds: filteredIds, data: data, ts: now)
            for c in serviceCallContinuations.values { c.yield(ev) }
        }
    }

    // MARK: - Lifecycle

    public func start() {
        if let loopTask, !loopTask.isCancelled { return }
        loopTask = Task { [weak self] in
            var backoffMs: UInt64 = 1_000
            while !Task.isCancelled {
                guard let self else { return }
                let began = Self.nowMs()
                do {
                    try await self.runSession()
                } catch is CancellationError {
                    return
                } catch HaAuthError.signedOut {
                    await self.setLink(.offline)
                    return
                } catch {
                    // Reconnect with backoff
                }
                await self.setLink(.offline)
                if Self.nowMs() - began > 30_000 {
                    backoffMs = 1_000
                }
                await self.sleepOrWake(milliseconds: backoffMs)
                backoffMs = min(backoffMs * 2, 30_000)
            }
        }
    }

    public func stop() {
        loopTask?.cancel()
        loopTask = nil
        setupTask?.cancel()
        setupTask = nil
        for t in setupSubtasks { t.cancel() }
        setupSubtasks.removeAll()
        saveTask?.cancel()
        saveTask = nil
        entityBroadcastTask?.cancel()
        entityBroadcastTask = nil
        lastEntityBroadcastMs = 0
        activeConnection?.close()
        activeConnection = nil
        failAllPending(with: HaSocketError.notConnected)
        eventSubs.removeAll()
        snapshot.link = .offline
        snapshot.currentUser = nil
        snapshot.isAdmin = false
        snapshot.remoteSharedConfig = nil
        snapshot.remoteConfigChecked = false
        snapshot.policyReady = false
        snapshot.haBrainActive = false
        snapshot.haBrainState = nil
        activePolicy = nil
        forcedChildSession = false
        lastAccessContextUserId = nil
        lastAccessContextIsAdmin = false
        lastAccessContextPolicies = []
        lastAccessContextRole = nil
        broadcastState()
        backoffTask?.cancel()
        backoffTask = nil
    }

    /// Wipes in-memory state, access context, and cached `ha-cache.json` on sign-out.
    public func clearAllLocalData() {
        stop()
        capabilitiesCache.removeAll()
        webrtcClientConfigCache.removeAll()
        nvrClipCache.removeAll()
        snapshot = HaStateSnapshot()
        if let cacheFileURL {
            try? FileManager.default.removeItem(at: cacheFileURL)
        }
        broadcastState()
    }

    // MARK: - Transport-Level Access Control Gate

    public func isRestrictedOrChildSession() -> Bool {
        activePolicy != nil || forcedChildSession
    }

    public func updateAccessContext(policies: [UserAccessPolicy], personRole: PersonRole) {
        let uid = snapshot.currentUser?.id
        let isAdmin = snapshot.isAdmin
        if lastAccessContextUserId == uid &&
            lastAccessContextIsAdmin == isAdmin &&
            lastAccessContextRole == personRole &&
            lastAccessContextPolicies == policies {
            return
        }
        lastAccessContextUserId = uid
        lastAccessContextIsAdmin = isAdmin
        lastAccessContextRole = personRole
        lastAccessContextPolicies = policies
        forcedChildSession = (!isAdmin && personRole == .child)
        recomputeAccessPolicy(policies: policies)
    }

    private func recomputeAccessPolicy(policies: [UserAccessPolicy]? = nil) {
        let resolvedPolicies = policies ?? snapshot.remoteSharedConfig?.entities.userAccessPolicies ?? []
        activePolicy = UserAccessControl.resolveActivePolicy(
            userId: snapshot.currentUser?.id,
            userName: snapshot.currentUser?.name,
            isAdmin: snapshot.isAdmin,
            policies: resolvedPolicies
        )
    }

    public func accessibleEntities() -> [String: Entity] {
        if !snapshot.isAdmin && !snapshot.policyReady {
            return [:]
        }
        let base = forcedChildSession
            ? snapshot.entities.filter { !Self.childBlockedDomains.contains($0.value.domain) }
            : snapshot.entities
        return UserAccessControl.filterEntities(base, areaOf: snapshot.areaOf, policy: activePolicy, config: cachedAppConfig)
    }

    public func accessibleAreas() -> [Area] {
        if !snapshot.isAdmin && !snapshot.policyReady {
            return []
        }
        return UserAccessControl.filterAreas(snapshot.areas, policy: activePolicy)
    }

    private static let childBlockedDomains: Set<String> = [
        "lock", "alarm_control_panel", "siren", "valve", "automation", "script",
        "homeassistant", "camera", "scene", "button", "remote",
    ]
    private static let childAllowlistOnlyDomains: Set<String> = ["switch", "input_boolean"]
    private static let restrictedCoverServices: Set<String> = [
        "open_cover", "set_cover_position", "toggle", "open_cover_tilt", "set_cover_tilt_position",
    ]

    private func enforceServiceAllowed(domain: String, service: String, entityIds: [String]) throws {
        if snapshot.isAdmin { return }
        if !snapshot.policyReady {
            throw HaSocketError.accessDenied("Access policy is still loading")
        }
        if domain == "device_tracker" && service == "see" && (forcedChildSession || activePolicy != nil) {
            throw HaSocketError.accessDenied("Tracker updates are restricted for this account")
        }
        if forcedChildSession {
            let explicitlyAllowListed = !entityIds.isEmpty && entityIds.allSatisfy { id in
                activePolicy?.allowedEntitiesByArea.values.contains(where: { $0.contains(id) }) == true
            }
            let blockedSwitchOrBool = Self.childAllowlistOnlyDomains.contains(domain) && !explicitlyAllowListed
            if Self.childBlockedDomains.contains(domain) || blockedSwitchOrBool || (domain == "cover" && Self.restrictedCoverServices.contains(service)) {
                throw HaSocketError.accessDenied("Restricted for child accounts")
            }
            if entityIds.contains(where: { $0.lowercased() == "all" }) {
                throw HaSocketError.accessDenied("Wildcard target 'all' is restricted")
            }
        }
        guard let policy = activePolicy else {
            if forcedChildSession && entityIds.isEmpty {
                let safeGlobal = (domain == "persistent_notification" && ["dismiss", "create"].contains(service))
                    || (domain == "tts")
                if !safeGlobal {
                    throw HaSocketError.accessDenied("Global \(domain).\(service) is restricted for child accounts")
                }
            }
            return
        }
        if entityIds.isEmpty {
            let safeGlobal = (domain == "persistent_notification" && ["dismiss", "create"].contains(service))
                || (domain == "tts")
            if !safeGlobal {
                throw HaSocketError.accessDenied("Global \(domain).\(service) is restricted")
            }
            return
        }
        let trackers = UserAccessControl.personLinkedTrackers(in: snapshot.entities)
        for id in entityIds {
            if id.lowercased() == "all" {
                throw HaSocketError.accessDenied("Wildcard target 'all' is restricted")
            }
            let ent = snapshot.entities[id] ?? Entity(id: id, state: "unknown", attrs: [:], lastChanged: 0)
            if !UserAccessControl.isEntityAllowed(ent, areaOf: snapshot.areaOf, policy: policy, personTrackerIds: trackers, config: cachedAppConfig) {
                throw HaSocketError.accessDenied("Access restricted for \(id)")
            }
        }
    }

    private func enforceCameraAllowed(entityId: String) throws {
        if snapshot.isAdmin { return }
        if !snapshot.policyReady {
            throw HaSocketError.accessDenied("Access policy is still loading")
        }
        if forcedChildSession {
            throw HaSocketError.accessDenied("Camera access restricted for child accounts")
        }
        guard let policy = activePolicy else { return }
        if UserAccessControl.isExpiredPolicy(policy) {
            throw HaSocketError.accessDenied("Guest pass has expired")
        }
        let secAllowed = (policy.allowedTabs.isEmpty && policy.allowedSubViews.isEmpty)
            || UserAccessControl.isSubViewAllowed(SpaceMigration.subviewSecurity, policy: policy)
        if !secAllowed {
            throw HaSocketError.accessDenied("Camera access restricted for \(entityId)")
        }
        let ent = snapshot.entities[entityId] ?? Entity(id: entityId, state: "unknown", attrs: [:], lastChanged: 0)
        let trackers = UserAccessControl.personLinkedTrackers(in: snapshot.entities)
        if !UserAccessControl.isEntityAllowed(ent, areaOf: snapshot.areaOf, policy: policy, personTrackerIds: trackers, config: cachedAppConfig) {
            throw HaSocketError.accessDenied("Camera access restricted for \(entityId)")
        }
    }

    public func reconnect() {
        activeConnection?.close()
        backoffTask?.cancel()
        backoffTask = nil
    }

    private func setLink(_ link: HaLinkState) {
        if snapshot.link != link {
            snapshot.link = link
            broadcastState()
        }
    }

    private func sleepOrWake(milliseconds: UInt64) async {
        backoffTask?.cancel()
        let t = Task<Void, Never> {
            _ = try? await Task.sleep(nanoseconds: milliseconds * 1_000_000)
        }
        backoffTask = t
        await t.value
        if backoffTask == t { backoffTask = nil }
    }

    // MARK: - WebSocket Session

    private func runSession() async throws {
        let base = await endpoints.ha()
        guard !base.isBlank else {
            setLink(.offline)
            return
        }
        setLink(.connecting)
        let wsBase: String
        if base.lowercased().hasPrefix("https://") {
            wsBase = "wss://" + base.dropFirst("https://".count)
        } else if base.lowercased().hasPrefix("http://") {
            wsBase = "ws://" + base.dropFirst("http://".count)
        } else {
            wsBase = "ws://" + base
        }
        guard let url = URL(string: "\(wsBase)/api/websocket") else {
            throw HaSocketError.invalidURL(wsBase)
        }
        let conn = try await wsTransport.connect(url: url)
        let pingTask = Task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 20_000_000_000)
                if Task.isCancelled { break }
                do {
                    try await conn.ping()
                } catch {
                    conn.close()
                    break
                }
            }
        }
        defer {
            pingTask.cancel()
            conn.close()
            activeConnection = nil
            failAllPending(with: HaSocketError.notConnected)
            eventSubs.removeAll()
        }

        while !Task.isCancelled {
            let text = try await conn.receiveText()
            let parsed = try JSONValue.parse(text)
            let messages: [JSONObject]
            if let arr = parsed.arrayValue {
                messages = arr.compactMap(\.objectValue)
            } else if let obj = parsed.objectValue {
                messages = [obj]
            } else {
                messages = []
            }
            for msg in messages {
                try await handleMessage(conn: conn, msg: msg)
            }
        }
    }

    private func handleMessage(conn: HAWebSocketConnection, msg: JSONObject) async throws {
        switch msg.str("type") {
        case "auth_required":
            let tok = try await auth.token()
            let payload: JSONValue = .object([
                "type": .string("auth"),
                "access_token": .string(tok),
            ])
            try await conn.send(text: try payload.encodedString())

        case "auth_invalid":
            await auth.invalidate()
            conn.close()

        case "auth_ok":
            activeConnection = conn
            setLink(.online)
            setupTask?.cancel()
            setupTask = Task { [weak self] in
                try? await self?.setupAfterAuth()
            }

        case "result":
            guard let id = msg.int("id"), let cont = pending.removeValue(forKey: id) else { return }
            if msg.bool("success") == true {
                cont.resume(returning: msg["result"] ?? .object([:]))
            } else {
                let errMsg = msg.obj("error")?.str("message") ?? "Home Assistant refused"
                cont.resume(throwing: HaSocketError.refused(errMsg))
            }

        case "event":
            guard let evId = msg.int("id"), let ev = msg.obj("event") else { return }
            if evId == entitySubId {
                let wasReplace = replaceEntitiesOnNext
                let base: [String: Entity]
                if replaceEntitiesOnNext {
                    replaceEntitiesOnNext = false
                    base = [:]
                } else {
                    base = snapshot.entities
                }
                snapshot.entities = Compressed.apply(current: base, event: ev)
                broadcastEntityDeltaCoalesced(immediate: wasReplace)
                scheduleCacheSave()
            } else if let handler = eventSubs[evId] {
                handler(ev)
            }

        default:
            break
        }
    }

    private func setupAfterAuth() async throws {
        // 1. Identify current HA user & admin privileges
        if let u = try? await call("auth/current_user").objectValue {
            let name = u.str("name")?.nilIfBlank ?? "Home Assistant user"
            let user = HaUser(
                id: u.str("id") ?? "",
                name: name,
                isAdmin: u.bool("is_admin") == true,
                isOwner: u.bool("is_owner") == true
            )
            snapshot.currentUser = user
            snapshot.isAdmin = user.isAdmin
            broadcastState()
        }

        // 1b. Fetch HA home timezone & unit system so travel devices keep schedules & units accurate
        if let cfgObj = try? await call("get_config").objectValue {
            if let tzId = cfgObj.str("time_zone")?.nilIfBlank,
               TimeZone(identifier: tzId) != nil {
                snapshot.homeTimeZoneId = tzId
            }
            snapshot.homeUnitSystem = HaUnitSystem.fromGetConfig(cfgObj)
            broadcastState()
        }

        // 2. Subscribe to compressed entities
        let subId = allocateId()
        entitySubId = subId
        replaceEntitiesOnNext = true
        _ = try await sendAndAwait(id: subId, payload: [
            "id": .int(Int64(subId)),
            "type": .string("subscribe_entities"),
        ], timeoutMs: 15_000)

        // 3. Load single HA-wide shared household config + probe optional HA Brain + synced House Brain log + Family Chat
        cachedAppConfig = await endpoints.currentConfig()
        sharedConfigLoaded = false
        do {
            _ = try await loadSharedConfig()
            sharedConfigLoaded = true
        } catch {
            // Only mark policyReady for admins or when HA explicitly reported no shared config doc.
            let msg = String(describing: error).lowercased()
            if msg.contains("config not found") || msg.contains("config_not_found") {
                sharedConfigLoaded = true
            }
        }
        for t in setupSubtasks { t.cancel() }
        setupSubtasks = [
            Task { [weak self] in
                guard let self, !Task.isCancelled else { return }
                _ = await self.probeHaBrain()
                guard !Task.isCancelled else { return }
                _ = await self.loadBrainLog()
            },
            Task { [weak self] in
                guard let self, !Task.isCancelled else { return }
                _ = await self.loadFamilyMessages()
            },
            Task { [weak self] in
                guard let self, !Task.isCancelled else { return }
                _ = await self.refreshNotifyServices()
            },
        ]
        if snapshot.isAdmin {
            setupSubtasks.append(
                Task { [weak self] in
                    guard let self, !Task.isCancelled else { return }
                    await self.ingestRelayedFamilyMessages()
                }
            )
        }

        // 4. Floor, Area, Device & Entity registries
        let floorList = (try? await call("config/floor_registry/list").arrayValue?.compactMap(\.objectValue)) ?? []
        var floorNames: [String: String] = [:]
        var floorLevels: [String: Int] = [:]
        for f in floorList {
            guard let fid = f.str("floor_id") else { continue }
            floorNames[fid] = f.str("name") ?? ""
            floorLevels[fid] = f.int("level") ?? 0
        }

        let areaList = (try? await call("config/area_registry/list").arrayValue?.compactMap(\.objectValue)) ?? []
        snapshot.areas = areaList.compactMap { a in
            guard let aid = a.str("area_id") else { return nil }
            let f = a.str("floor_id")
            return Area(
                id: aid,
                name: a.str("name") ?? aid,
                floor: f.map { floorNames[$0] ?? $0 },
                icon: a.str("icon"),
                floorLevel: f.flatMap { floorLevels[$0] } ?? 99
            )
        }

        let devList = (try? await call("config/device_registry/list").arrayValue?.compactMap(\.objectValue)) ?? []
        var devs: [String: HaDevice] = [:]
        var deviceArea: [String: String] = [:]
        for d in devList {
            guard let did = d.str("id") else { continue }
            devs[did] = HaDevice(
                name: d.str("name_by_user") ?? d.str("name") ?? "",
                model: d.str("model"),
                manufacturer: d.str("manufacturer")
            )
            if let aid = d.str("area_id") {
                deviceArea[did] = aid
            }
        }

        let displayResp = try? await call("config/entity_registry/list_for_display").objectValue
        let shown = displayResp?.arr("entities")?.compactMap(\.objectValue) ?? []
        let excluded = Set(await endpoints.currentConfig().entities.excludedEntities)
        func isHidden(_ e: JSONObject) -> Bool {
            guard let hb = e.str("hb") else { return false }
            return hb != "false" && !hb.isBlank
        }

        var devMap: [String: HaDevice] = [:]
        var platMap: [String: String] = [:]
        var hiddenSet = excluded
        var areaMap: [String: String] = [:]
        for e in shown {
            guard let ei = e.str("ei") else { continue }
            if let di = e.str("di"), let dev = devs[di] {
                devMap[ei] = dev
            }
            if let pl = e.str("pl"), !pl.isBlank {
                platMap[ei] = pl
            }
            if isHidden(e) {
                hiddenSet.insert(ei)
            } else if !excluded.contains(ei) {
                let area = e.str("ai") ?? e.str("di").flatMap { deviceArea[$0] }
                if let area { areaMap[ei] = area }
            }
        }
        snapshot.deviceOf = devMap
        snapshot.platformOf = platMap
        snapshot.hiddenIds = hiddenSet
        snapshot.areaOf = areaMap

        await refreshLabels(cachedDevices: devList, cachedDisplayEntities: shown)
        recomputeAccessPolicy()
        snapshot.policyReady = snapshot.isAdmin || sharedConfigLoaded
        broadcastState()

        // 5. Subscribe to registry / label updates (admin-only in HA; non-admins refresh on foreground)
        if snapshot.isAdmin {
            for evType in ["device_registry_updated", "entity_registry_updated", "label_registry_updated"] {
                _ = try? await subscribeEvent(type: evType, timeoutMs: 4_000) { [weak self] _ in
                    Task { await self?.refreshLabels() }
                }
            }
        }

        // 6. Live-refresh shared household config, synced House Brain log, and Family Chat when updated
        _ = try? await subscribeEvent(type: "lovelace_updated", timeoutMs: 4_000) { [weak self] ev in
            let urlPath = ev.obj("data")?.str("url_path")
            if urlPath == AppConfig.haConfigStorageUrlPath {
                Task { _ = try? await self?.loadSharedConfig() }
            } else if urlPath == BrainLogSync.haStorageUrlPath {
                Task { _ = await self?.loadBrainLog() }
            } else if urlPath == FamilyMessaging.haStorageUrlPath {
                Task { _ = await self?.loadFamilyMessages() }
            }
        }

        // 7. Subscribe to persistent notifications for all users (admins ingest relays, non-admins refresh pending relays)
        _ = try? await subscribeEvent(type: "persistent_notifications_updated", timeoutMs: 4_000) { [weak self] _ in
            Task {
                guard let self else { return }
                if await self.snapshot.isAdmin {
                    await self.ingestRelayedFamilyMessages()
                } else {
                    _ = await self.loadFamilyMessages()
                }
            }
        }
        // 8. Subscribe to intercom events (HA restricts custom event subscriptions to admins)
        if snapshot.isAdmin {
            _ = try? await subscribeEvent(type: AppConfig.haIntercomEventType, timeoutMs: 6_000) { [weak self] ev in
                if let parsed = Self.parseIntercomEvent(ev) {
                    Task { await self?.broadcastIntercom(parsed) }
                }
            }
        }

        scheduleCacheSave()
    }

    // MARK: - Optional Always-On HA Brain (`house_control`)

    @discardableResult
    public func probeHaBrain() async -> Bool {
        if let res = try? await call(HouseControlProtocol.cmdPing) {
            snapshot.haBrainActive = true
            if let obj = res.objectValue {
                snapshot.protocolReadOnlyReason = HouseControlProtocol.checkPingCompatibility(obj).readOnlyReason
            } else {
                snapshot.protocolReadOnlyReason = nil
            }
            await subscribeHaBrain()
            broadcastState()
            return true
        }
        snapshot.haBrainActive = false
        snapshot.protocolReadOnlyReason = nil
        snapshot.haBrainState = nil
        broadcastState()
        return false
    }

    private func subscribeHaBrain() async {
        let subId = allocateId()
        eventSubs[subId] = { [weak self] ev in
            Task { await self?.handleHaBrainDelta(ev) }
        }
        do {
            let res = try await sendAndAwait(id: subId, payload: [
                "id": .int(Int64(subId)),
                "type": .string(HouseControlProtocol.cmdSubscribe),
            ], timeoutMs: 5_000)
            if let obj = res.objectValue {
                snapshot.haBrainState = HouseControlProtocol.parseStateSnapshot(obj)
                broadcastState()
            }
        } catch {
            eventSubs.removeValue(forKey: subId)
        }
    }

    private func handleHaBrainDelta(_ ev: JSONObject) async {
        let delta = HouseControlProtocol.parseDeltaEvent(ev)
        let cur = snapshot.haBrainState ?? HouseControlProtocol.StateSnapshot()
        snapshot.haBrainState = HouseControlProtocol.applyDelta(current: cur, delta: delta)
        broadcastState()
        if delta.changed.contains(where: { $0 == "shared_config" || $0 == "promises" || $0 == "thermostats" }) {
            _ = try? await loadSharedConfig()
        }
    }

    @discardableResult
    public func callHaBrain(_ type: String, payload: JSONObject = [:]) async -> Bool {
        (try? await call(type, extra: payload)) != nil
    }

    public func syncHaBrainRules(promises: [HousePromise], thermostats: [VirtualThermostatConfig]) async {
        _ = await callHaBrain(
            HouseControlProtocol.cmdSyncPromises,
            payload: HouseControlProtocol.syncPromisesPayload(promises)
        )
        _ = await callHaBrain(
            HouseControlProtocol.cmdSyncThermostats,
            payload: HouseControlProtocol.syncThermostatsPayload(thermostats)
        )
    }

    private func subscribeEvent(
        type eventType: String,
        timeoutMs: UInt64,
        handler: @escaping @Sendable (JSONObject) -> Void
    ) async throws -> Int {
        let subId = allocateId()
        eventSubs[subId] = handler
        do {
            _ = try await sendAndAwait(id: subId, payload: [
                "id": .int(Int64(subId)),
                "type": .string("subscribe_events"),
                "event_type": .string(eventType),
            ], timeoutMs: timeoutMs)
            return subId
        } catch {
            eventSubs.removeValue(forKey: subId)
            throw error
        }
    }

    // MARK: - Core RPC

    public func call(
        _ type: String,
        extra: JSONObject = [:],
        timeoutMs: UInt64 = 15_000
    ) async throws -> JSONValue {
        if let reason = snapshot.protocolReadOnlyReason, HouseControlProtocol.isMutatingCommand(type) {
            throw HaSocketError.refused("Read-only mode: \(reason)")
        }
        let id = allocateId()
        var payload = extra
        payload["id"] = .int(Int64(id))
        payload["type"] = .string(type)
        return try await sendAndAwait(id: id, payload: payload, timeoutMs: timeoutMs)
    }

    private func allocateId() -> Int {
        let id = nextId
        nextId += 1
        return id
    }

    private func sendAndAwait(id: Int, payload: JSONObject, timeoutMs: UInt64) async throws -> JSONValue {
        guard let conn = activeConnection else {
            throw HaSocketError.notConnected
        }
        let text = try JSONValue.object(payload).encodedString()
        let timeoutTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: timeoutMs * 1_000_000)
            if !Task.isCancelled {
                await self?.timeoutPending(id: id)
            }
        }
        defer { timeoutTask.cancel() }

        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { cont in
                if Task.isCancelled {
                    cont.resume(throwing: CancellationError())
                    return
                }
                pending[id] = cont
                Task {
                    do {
                        try await conn.send(text: text)
                    } catch {
                        self.failPending(id: id, error: error)
                    }
                }
            }
        } onCancel: {
            Task { [weak self] in
                await self?.failPending(id: id, error: CancellationError())
            }
        }
    }

    private func timeoutPending(id: Int) {
        if let cont = pending.removeValue(forKey: id) {
            cont.resume(throwing: HaSocketError.timeout)
        }
    }

    private func failPending(id: Int, error: Error) {
        if let cont = pending.removeValue(forKey: id) {
            cont.resume(throwing: error)
        }
    }

    private func failAllPending(with error: Error) {
        let current = pending
        pending.removeAll()
        for cont in current.values {
            cont.resume(throwing: error)
        }
    }

    // MARK: - Shared Config Sync

    @discardableResult
    public func loadSharedConfig() async throws -> SharedHomeConfig? {
        cachedAppConfig = await endpoints.currentConfig()
        var resolved: SharedHomeConfig?
        do {
            if let doc = try await call("lovelace/config", extra: [
                "url_path": .string(AppConfig.haConfigStorageUrlPath),
            ]).objectValue {
                resolved = AppConfig.parseSharedFromLovelaceDoc(doc)
            }
        } catch {
            let msg = String(describing: error).lowercased()
            if !(msg.contains("config not found") || msg.contains("config_not_found")) {
                throw error
            }
        }
        if let resolved {
            snapshot.remoteSharedConfig = resolved
        }
        sharedConfigLoaded = true
        recomputeAccessPolicy()
        snapshot.remoteConfigChecked = true
        broadcastState()
        return resolved
    }

    public func saveSharedConfig(_ shared: SharedHomeConfig) async throws {
        guard snapshot.isAdmin else {
            throw HaSocketError.adminRequired
        }
        let urlPath = AppConfig.haConfigStorageUrlPath
        let remoteDoc = (try? await call("lovelace/config", extra: ["url_path": .string(urlPath)])).flatMap(\.objectValue)
        let doc = AppConfig.mergeLovelaceConfigDoc(remoteDoc, AppConfig.buildLovelaceConfigDoc(shared))
        let savePayload: JSONObject = [
            "url_path": .string(urlPath),
            "config": .object(doc),
        ]
        do {
            _ = try await call("lovelace/config/save", extra: savePayload)
        } catch {
            _ = try? await call("lovelace/dashboards/create", extra: [
                "url_path": .string(urlPath),
                "title": .string("House Console Config"),
                "icon": .string("mdi:home-cog"),
                "require_admin": .bool(false),
                "show_in_sidebar": .bool(false),
                "mode": .string("storage"),
            ])
            _ = try await call("lovelace/config/save", extra: savePayload)
        }
        snapshot.remoteSharedConfig = shared
        snapshot.remoteConfigChecked = true
        broadcastState()
    }

    @discardableResult
    public func loadBrainLog() async -> [BrainLogEntry] {
        if let doc = try? await call("lovelace/config", extra: [
            "url_path": .string(BrainLogSync.haStorageUrlPath),
        ]).objectValue {
            snapshot.brainLog = BrainLogSync.parseFromLovelaceDoc(doc)
            broadcastState()
        }
        return snapshot.brainLog
    }

    // MARK: - Family Direct & Group Messaging

    @discardableResult
    public func refreshNotifyServices() async -> Set<String> {
        if let notifyObj = try? await call("get_services").objectValue?["notify"]?.objectValue {
            let keys = Set(notifyObj.keys)
            if !keys.isEmpty {
                snapshot.notifyServices = keys
                broadcastState()
            }
        }
        return snapshot.notifyServices
    }

    /// Sends a high-priority alarm-stream ring push to a household member's Home Assistant mobile_app notify service.
    @discardableResult
    public func ringLostPhone(notifyService: String) async throws -> String {
        let clean = notifyService.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "notify.", with: "")
        guard clean.hasPrefix("mobile_app_"), !isRestrictedOrChildSession() else {
            throw NSError(domain: "HouseCore", code: 403, userInfo: [NSLocalizedDescriptionKey: "Only unrestricted accounts can ring household phones"])
        }
        let avail = snapshot.notifyServices.isEmpty ? await refreshNotifyServices() : snapshot.notifyServices
        guard avail.contains(clean) || avail.isEmpty else {
            throw NSError(domain: "HouseCore", code: 404, userInfo: [NSLocalizedDescriptionKey: "Notify service \(clean) not found in Home Assistant"])
        }
        _ = try await call("call_service", extra: [
            "domain": .string("notify"),
            "service": .string(clean),
            "service_data": .object([
                "title": .string("Find My Phone"),
                "message": .string("Find My Phone Alert — House Control is ringing this device."),
                "data": .object([
                    "ttl": .int(0),
                    "priority": .string("high"),
                    "channel": .string("alarm_stream"),
                    "push": .object([
                        "sound": .object([
                            "name": .string("default"),
                            "critical": .int(1),
                            "volume": .double(1.0),
                        ]),
                    ]),
                ]),
            ]),
        ])
        return clean
    }

    private func parseRelayedFamilyMessages(raw: [JSONValue]) -> [(String, FamilyMessage)] {
        let entitiesSnap = snapshot.entities
        var relayed: [(String, FamilyMessage)] = []
        for el in raw {
            guard let o = el.objectValue,
                  let nid = o.str("notification_id"),
                  let msg = FamilyMessaging.parseRelayEnvelope(notificationId: nid, body: o.str("message") ?? "") else {
                continue
            }
            let creatorUserId = o.obj("context")?.str("user_id")
            guard let senderEnt = entitiesSnap[msg.senderPersonId] else { continue }
            if let creatorUserId, !creatorUserId.isBlank,
               let senderUid = senderEnt.str("user_id"), !senderUid.isBlank,
               creatorUserId != senderUid {
                continue
            }
            relayed.append((nid, msg))
        }
        return relayed
    }

    @discardableResult
    public func loadFamilyMessages() async -> [FamilyMessage] {
        let remote: [FamilyMessage]? = (try? await call("lovelace/config", extra: [
            "url_path": .string(FamilyMessaging.haStorageUrlPath),
        ]).objectValue).map { FamilyMessaging.parseFromLovelaceDoc($0) }
        let rawRelays = (try? await call("persistent_notification/get").arrayValue) ?? []
        let pendingRelays = parseRelayedFamilyMessages(raw: rawRelays).map(\.1)
        if remote != nil || !pendingRelays.isEmpty {
            snapshot.familyMessages = FamilyMessaging.mergeMessages(
                local: snapshot.familyMessages,
                remote: (remote ?? []) + pendingRelays
            )
            broadcastState()
        }
        return snapshot.familyMessages
    }

    private func persistFamilyMessagesAdmin(extra: [FamilyMessage]) async throws {
        let urlPath = FamilyMessaging.haStorageUrlPath
        let remote: [FamilyMessage]
        if let doc = (try? await call("lovelace/config", extra: ["url_path": .string(urlPath)]))?.objectValue {
            remote = FamilyMessaging.parseFromLovelaceDoc(doc)
        } else {
            remote = snapshot.familyMessages
        }
        let merged = FamilyMessaging.mergeMessages(local: snapshot.familyMessages + extra, remote: remote)
        let doc = FamilyMessaging.buildLovelaceDoc(messages: merged, updatedAt: Int64(Date().timeIntervalSince1970 * 1000))
        let savePayload: JSONObject = [
            "url_path": .string(urlPath),
            "config": .object(doc),
        ]
        do {
            _ = try await call("lovelace/config/save", extra: savePayload)
        } catch {
            _ = try? await call("lovelace/dashboards/create", extra: [
                "url_path": .string(urlPath),
                "title": .string("House Console Family Chat"),
                "icon": .string("mdi:message-text"),
                "require_admin": .bool(false),
                "show_in_sidebar": .bool(false),
                "mode": .string("storage"),
            ])
            _ = try await call("lovelace/config/save", extra: savePayload)
        }
        snapshot.familyMessages = merged
        broadcastState()
    }

    public func ingestRelayedFamilyMessages() async {
        guard snapshot.isAdmin, snapshot.link == .online else { return }
        let raw = (try? await call("persistent_notification/get").arrayValue) ?? []
        let relayed = parseRelayedFamilyMessages(raw: raw)
        guard !relayed.isEmpty else { return }
        var promoted: [(String, FamilyMessage)] = []
        for (nid, msg) in relayed {
            var upgraded = msg
            if msg.audioMediaId.isEmpty, !msg.audioBase64.isEmpty,
               let decoded = Data(base64Encoded: msg.audioBase64),
               decoded.count >= 128,
               decoded.count <= 2_500_000,
               Self.isValidAudioData(decoded) {
                let rawSuffix = String(msg.id.suffix(4))
                let safeSuffix = String(rawSuffix.unicodeScalars.map { CharacterSet.alphanumerics.contains($0) || $0 == "_" || $0 == "-" ? Character($0) : "0" })
                let fileName = "fmsg_\(msg.ts)_\(safeSuffix).m4a"
                if let mediaId = try? await uploadLocalMedia(fileName: fileName, bytes: decoded, mimeType: "audio/mp4") {
                    upgraded.audioMediaId = mediaId
                    upgraded.audioBase64 = ""
                }
            } else if !msg.audioBase64.isEmpty {
                upgraded.audioBase64 = ""
            }
            promoted.append((nid, upgraded))
        }
        do {
            try await persistFamilyMessagesAdmin(extra: promoted.map(\.1))
            for (nid, _) in promoted {
                _ = try? await call("call_service", extra: [
                    "domain": .string("persistent_notification"),
                    "service": .string("dismiss"),
                    "service_data": .object(["notification_id": .string(nid)]),
                ])
            }
        } catch {
            // Best-effort relay sweep; retried on next notification event or reconnect
        }
    }

    @discardableResult
    public func sendFamilyMessage(
        senderPersonId: String,
        senderName: String,
        senderDeviceId: String,
        recipientPersonId: String,
        recipientName: String,
        text: String
    ) async throws -> FamilyMessage {
        let clean = String(text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(FamilyMessaging.maxTextLength))
        guard !clean.isEmpty else {
            throw HaSocketError.refused("Message cannot be empty")
        }

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let devPrefix = senderDeviceId.isEmpty ? "ios" : String(senderDeviceId.prefix(10))
        let msgId = "\(devPrefix)_\(nowMs)_\(Int.random(in: 1000...9999))"
        let availNotify = snapshot.notifyServices.isEmpty ? await refreshNotifyServices() : snapshot.notifyServices
        let targets = FamilyMessaging.resolveNotifyServices(
            recipientPersonId: recipientPersonId,
            senderPersonId: senderPersonId,
            entities: snapshot.entities,
            availableNotifyServices: availNotify
        )
        let pushTitle = recipientPersonId == FamilyMessaging.familyGroupId ? "\(senderName) · Family" : senderName
        let threadKey = FamilyMessaging.threadKey(senderPersonId, recipientPersonId)

        var pushCount = 0
        for svc in targets where svc.hasPrefix("mobile_app_") {
            let ok = (try? await call("call_service", extra: [
                "domain": .string("notify"),
                "service": .string(svc),
                "service_data": .object([
                    "title": .string(pushTitle),
                    "message": .string(clean),
                    "data": .object([
                        "tag": .string("hc-msg-\(String(threadKey.prefix(48)))"),
                        "group": .string("house-family-chat"),
                        "channel": .string("Family Messages"),
                    ]),
                ]),
            ])) != nil
            if ok { pushCount += 1 }
        }

        let deliveryNote: String = {
            if recipientPersonId == FamilyMessaging.homeId { return "Sent to Home Tablet" }
            if pushCount > 1 { return "In-app + pushed to \(pushCount) devices" }
            if pushCount == 1 { return "In-app + phone push sent" }
            return "Delivered in House Console"
        }()

        let message = FamilyMessage(
            id: msgId,
            ts: nowMs,
            senderPersonId: senderPersonId,
            senderName: senderName,
            senderDeviceId: senderDeviceId,
            recipientPersonId: recipientPersonId,
            recipientName: recipientName,
            text: clean,
            pushSent: pushCount > 0,
            deliveryNote: deliveryNote
        )

        snapshot.familyMessages = FamilyMessaging.mergeMessages(local: snapshot.familyMessages + [message], remote: [])
        broadcastState()

        do {
            if snapshot.isAdmin {
                try await persistFamilyMessagesAdmin(extra: [message])
            } else {
                _ = try await call("call_service", extra: [
                    "domain": .string("persistent_notification"),
                    "service": .string("create"),
                    "service_data": .object([
                        "notification_id": .string("\(FamilyMessaging.relayNotifPrefix)\(msgId)"),
                        "title": .string("Family Message Relay"),
                        "message": .string(FamilyMessaging.encodeRelayEnvelope(message)),
                    ]),
                ])
            }
        } catch {
            snapshot.familyMessages.removeAll { $0.id == msgId }
            broadcastState()
            throw error
        }
        return message
    }

    @discardableResult
    public func sendFamilyVoiceMessage(
        senderPersonId: String,
        senderName: String,
        senderDeviceId: String,
        recipientPersonId: String,
        recipientName: String,
        audioBytes: Data,
        durationSec: Int,
        waveform: [Int],
        preUploadedMediaId: String? = nil
    ) async throws -> FamilyMessage {
        let trimmedPre = preUploadedMediaId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard audioBytes.count >= 256 || !trimmedPre.isEmpty else {
            throw HaSocketError.refused("Voice clip is too short")
        }

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let devPrefix = senderDeviceId.isEmpty ? "ios" : String(senderDeviceId.prefix(10))
        let msgId = "\(devPrefix)_\(nowMs)_\(Int.random(in: 1000...9999))"
        let cleanDur = min(max(durationSec, 1), 60)
        let cleanWave = Array(waveform.prefix(24)).map { min(max($0, 8), 100) }

        var uploadedMediaId = trimmedPre
        var inlineBase64 = ""
        if uploadedMediaId.isEmpty {
            if snapshot.isAdmin {
                uploadedMediaId = try await uploadLocalMedia(fileName: "fmsg_\(nowMs).m4a", bytes: audioBytes, mimeType: "audio/mp4")
            } else if let direct = try? await uploadLocalMedia(fileName: "fmsg_\(nowMs).m4a", bytes: audioBytes, mimeType: "audio/mp4"), !direct.isEmpty {
                uploadedMediaId = direct
            } else {
                guard audioBytes.count <= FamilyMessaging.maxInlineAudioBytes else {
                    throw HaSocketError.refused("Keep voice notes under ~12 seconds on standard accounts")
                }
                inlineBase64 = audioBytes.base64EncodedString()
            }
        }

        let summaryText = FamilyMessaging.voiceNoteSummaryText(durationSec: cleanDur)
        let availNotify = snapshot.notifyServices.isEmpty ? await refreshNotifyServices() : snapshot.notifyServices
        let targets = FamilyMessaging.resolveNotifyServices(
            recipientPersonId: recipientPersonId,
            senderPersonId: senderPersonId,
            entities: snapshot.entities,
            availableNotifyServices: availNotify
        )
        let pushTitle = recipientPersonId == FamilyMessaging.familyGroupId ? "\(senderName) · Family" : senderName
        let threadKey = FamilyMessaging.threadKey(senderPersonId, recipientPersonId)

        var pushCount = 0
        for svc in targets where svc.hasPrefix("mobile_app_") {
            let ok = (try? await call("call_service", extra: [
                "domain": .string("notify"),
                "service": .string(svc),
                "service_data": .object([
                    "title": .string(pushTitle),
                    "message": .string("🎤 \(summaryText)"),
                    "data": .object([
                        "tag": .string("hc-msg-\(String(threadKey.prefix(48)))"),
                        "group": .string("house-family-chat"),
                        "channel": .string("Family Messages"),
                    ]),
                ]),
            ])) != nil
            if ok { pushCount += 1 }
        }

        let deliveryNote: String = {
            if recipientPersonId == FamilyMessaging.homeId { return "Voice note sent to Home Tablet" }
            if pushCount > 1 { return "Voice note + pushed to \(pushCount) devices" }
            if pushCount == 1 { return "Voice note + phone push sent" }
            return "Voice note delivered in House Console"
        }()

        let message = FamilyMessage(
            id: msgId,
            ts: nowMs,
            senderPersonId: senderPersonId,
            senderName: senderName,
            senderDeviceId: senderDeviceId,
            recipientPersonId: recipientPersonId,
            recipientName: recipientName,
            text: summaryText,
            pushSent: pushCount > 0,
            deliveryNote: deliveryNote,
            audioMediaId: uploadedMediaId,
            audioBase64: inlineBase64,
            audioDurationSec: cleanDur,
            audioWaveform: cleanWave
        )

        snapshot.familyMessages = FamilyMessaging.mergeMessages(local: snapshot.familyMessages + [message], remote: [])
        broadcastState()

        do {
            if snapshot.isAdmin {
                try await persistFamilyMessagesAdmin(extra: [message])
            } else {
                _ = try await call("call_service", extra: [
                    "domain": .string("persistent_notification"),
                    "service": .string("create"),
                    "service_data": .object([
                        "notification_id": .string("\(FamilyMessaging.relayNotifPrefix)\(msgId)"),
                        "title": .string("Family Message Relay"),
                        "message": .string(FamilyMessaging.encodeRelayEnvelope(message)),
                    ]),
                ])
            }
        } catch {
            snapshot.familyMessages.removeAll { $0.id == msgId }
            broadcastState()
            throw error
        }
        return message
    }

    // MARK: - Registries & Labels

    public func refreshLabelsIfNonAdmin() async {
        guard !snapshot.isAdmin, snapshot.link == .online else { return }
        await refreshLabels()
    }

    public func refreshLabels(
        cachedDevices: [JSONObject]? = nil,
        cachedDisplayEntities: [JSONObject]? = nil
    ) async {
        let labelList = (try? await call("config/label_registry/list").arrayValue?.compactMap(\.objectValue)) ?? []
        let devList: [JSONObject]
        if let cachedDevices {
            devList = cachedDevices
        } else {
            devList = (try? await call("config/device_registry/list").arrayValue?.compactMap(\.objectValue)) ?? []
        }
        var entList = (try? await call("config/entity_registry/list").arrayValue?.compactMap(\.objectValue)) ?? []
        if entList.isEmpty {
            if let cachedDisplayEntities {
                entList = cachedDisplayEntities
            } else if let displayResp = try? await call("config/entity_registry/list_for_display").objectValue {
                entList = displayResp.arr("entities")?.compactMap(\.objectValue) ?? []
            }
        }
        if !entList.isEmpty {
            var platforms = snapshot.platformOf
            for e in entList {
                let ei = e.str("entity_id") ?? e.str("ei")
                let pl = e.str("platform") ?? e.str("pl")
                if let ei, !ei.isBlank, let pl, !pl.isBlank {
                    platforms[ei] = pl
                }
            }
            snapshot.platformOf = platforms
        }
        snapshot.labelsOf = Self.resolveEntityLabels(
            labelRegistry: labelList,
            deviceRegistry: devList,
            entityRegistry: entList
        )
        broadcastState()
    }

    // MARK: - Services

    public func service(
        domain: String,
        service: String,
        data: JSONObject,
        recordHabit: Bool = true,
        timeoutMs: UInt64 = 15_000
    ) async throws {
        var ids: [String] = []
        if let raw = data["entity_id"] {
            if let s = raw.stringValue {
                ids = [s]
            } else if let arr = raw.arrayValue {
                ids = arr.compactMap(\.stringValue)
            }
        }
        try enforceServiceAllowed(domain: domain, service: service, entityIds: ids)
        var pre: [String: Entity?] = [:]
        if recordHabit && !ids.isEmpty {
            for id in ids { pre[id] = snapshot.entities[id] }
        }
        _ = try await call("call_service", extra: [
            "domain": .string(domain),
            "service": .string(service),
            "service_data": .object(data),
        ], timeoutMs: timeoutMs)
        if recordHabit && !ids.isEmpty {
            emitCall(domain: domain, service: service, entityIds: ids, data: data, preStates: pre)
        }
    }

    public func callService(
        domain: String,
        service: String,
        entityIds: [String],
        data: JSONObject = [:],
        recordHabit: Bool = true,
        timeoutMs: UInt64 = 15_000
    ) async throws {
        try enforceServiceAllowed(domain: domain, service: service, entityIds: entityIds)
        var pre: [String: Entity?] = [:]
        if recordHabit && !entityIds.isEmpty {
            for id in entityIds { pre[id] = snapshot.entities[id] }
        }
        _ = try await call("call_service", extra: [
            "domain": .string(domain),
            "service": .string(service),
            "service_data": .object(data),
            "target": .object(["entity_id": .array(entityIds.map { .string($0) })]),
        ], timeoutMs: timeoutMs)
        if recordHabit {
            emitCall(domain: domain, service: service, entityIds: entityIds, data: data, preStates: pre)
        }
    }

    public func callService(
        domain: String,
        service: String,
        entityId: String,
        data: JSONObject = [:],
        recordHabit: Bool = true,
        timeoutMs: UInt64 = 15_000
    ) async throws {
        try enforceServiceAllowed(domain: domain, service: service, entityIds: [entityId])
        let pre: [String: Entity?] = recordHabit ? [entityId: snapshot.entities[entityId]] : [:]
        _ = try await call("call_service", extra: [
            "domain": .string(domain),
            "service": .string(service),
            "service_data": .object(data),
            "target": .object(["entity_id": .string(entityId)]),
        ], timeoutMs: timeoutMs)
        if recordHabit {
            emitCall(domain: domain, service: service, entityIds: [entityId], data: data, preStates: pre)
        }
    }

    public func executeServiceCalls(_ calls: [ServiceCallSpec], recordHabit: Bool = true) async {
        for c in calls {
            _ = try? await callService(
                domain: c.domain,
                service: c.service,
                entityId: c.entityId,
                data: c.data,
                recordHabit: recordHabit
            )
        }
    }

    public func callServiceRaw(domain: String, service: String, entityId: String, serviceDataJson: String) async throws {
        let data = (try? JSONValue.parse(serviceDataJson).objectValue) ?? [:]
        if !entityId.isBlank {
            try await callService(domain: domain, service: service, entityId: entityId, data: data)
        } else {
            try await self.service(domain: domain, service: service, data: data)
        }
    }

    // MARK: - History, Statistics, Logbook, Notifications, Forecast

    public func history(
        ids: [String],
        startMs: Int64,
        endMs: Int64,
        significantChangesOnly: Bool = false
    ) async throws -> [String: [JSONObject]] {
        let filteredIds: [String]
        if !snapshot.isAdmin && isRestrictedOrChildSession() {
            let visible = accessibleEntities()
            filteredIds = ids.filter { visible[$0] != nil }
            if filteredIds.isEmpty { return [:] }
        } else {
            filteredIds = ids
        }
        let res = try await call("history/history_during_period", extra: [
            "start_time": .string(Self.iso8601(ms: startMs)),
            "end_time": .string(Self.iso8601(ms: endMs)),
            "entity_ids": .array(filteredIds.map { .string($0) }),
            "minimal_response": .bool(false),
            "no_attributes": .bool(false),
            "significant_changes_only": .bool(significantChangesOnly),
        ])
        let dict = res.objectValue ?? [:]
        var out: [String: [JSONObject]] = [:]
        for (k, v) in dict {
            out[k] = v.arrayValue?.compactMap(\.objectValue) ?? []
        }
        return out
    }

    public func statistics(
        ids: [String],
        startMs: Int64,
        endMs: Int64,
        period: String,
        types: [String] = ["mean"]
    ) async throws -> [String: [JSONObject]] {
        let restricted = !snapshot.isAdmin && isRestrictedOrChildSession()
        let allowedEnts = restricted ? accessibleEntities() : [:]
        let filteredIds = restricted ? ids.filter { allowedEnts[$0] != nil } : ids
        if restricted && filteredIds.isEmpty { return [:] }
        let res = try await call("recorder/statistics_during_period", extra: [
            "start_time": .string(Self.iso8601(ms: startMs)),
            "end_time": .string(Self.iso8601(ms: endMs)),
            "statistic_ids": .array(filteredIds.map { .string($0) }),
            "period": .string(period),
            "types": .array(types.map { .string($0) }),
        ])
        let dict = res.objectValue ?? [:]
        var out: [String: [JSONObject]] = [:]
        for (k, v) in dict {
            out[k] = v.arrayValue?.compactMap(\.objectValue) ?? []
        }
        return out
    }

    public func logbookEvents(startMs: Int64, endMs: Int64) async throws -> [LogbookEntry] {
        let res = try await call("logbook/get_events", extra: [
            "start_time": .string(Self.iso8601(ms: startMs)),
            "end_time": .string(Self.iso8601(ms: endMs)),
        ]).arrayValue ?? []
        let restricted = !snapshot.isAdmin && isRestrictedOrChildSession()
        let allowedEnts = restricted ? accessibleEntities() : [:]
        return res.compactMap { el in
            guard let o = el.objectValue, let name = o.str("name") ?? o.str("entity_id") else { return nil }
            let entityId = o.str("entity_id")
            if restricted {
                guard let eid = entityId, allowedEnts[eid] != nil else { return nil }
            }
            let state = o.str("state")
            let msg: String
            if let m = o.str("message"), !m.isBlank {
                msg = m
            } else if let state {
                msg = "changed to \(state)"
            } else {
                return nil
            }
            let whenSec = o.double("when") ?? 0.0
            let fallbackDomain = entityId?.split(separator: ".").first.map(String.init)
            return LogbookEntry(
                whenMs: Int64(whenSec * 1000.0),
                name: name,
                message: msg,
                entityId: entityId,
                state: state,
                domain: o.str("domain") ?? fallbackDomain,
                contextName: o.str("context_name") ?? o.str("context_event_type"),
                contextEntityId: o.str("context_entity_id")
            )
        }
    }

    public func persistentNotifications() async throws -> [HaNotification] {
        if !snapshot.isAdmin && isRestrictedOrChildSession() {
            return []
        }
        let res = try await call("persistent_notification/get").arrayValue ?? []
        return res.compactMap { el in
            guard let o = el.objectValue, let id = o.str("notification_id") else { return nil }
            if id.hasPrefix(FamilyMessaging.relayNotifPrefix) { return nil }
            return HaNotification(
                id: id,
                title: o.str("title")?.nilIfBlank ?? "Home Assistant",
                message: o.str("message") ?? "",
                createdAt: o.str("created_at")
            )
        }
    }

    public func dismissNotification(_ notificationId: String) async throws {
        try await service(
            domain: "persistent_notification",
            service: "dismiss",
            data: ["notification_id": .string(notificationId)]
        )
    }

    public func forecast(entityId: String, type: String) async throws -> [JSONObject] {
        let r = try await call("call_service", extra: [
            "domain": .string("weather"),
            "service": .string("get_forecasts"),
            "service_data": .object(["type": .string(type)]),
            "target": .object(["entity_id": .string(entityId)]),
            "return_response": .bool(true),
        ])
        return r.objectValue?.obj("response")?.obj(entityId)?.arr("forecast")?.compactMap(\.objectValue) ?? []
    }

    public func getTodoItems(entityId: String) async throws -> [String] {
        let r = try await call("call_service", extra: [
            "domain": .string("todo"),
            "service": .string("get_items"),
            "service_data": .object(["status": .array([.string("needs_action")])]),
            "target": .object(["entity_id": .string(entityId)]),
            "return_response": .bool(true),
        ])
        let items = r.objectValue?.obj("response")?.obj(entityId)?.arr("items") ?? []
        return items.compactMap { $0.objectValue?.str("summary")?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    // MARK: - Cameras (WebRTC + HLS + Still)

    public func cameraCapabilities(entityId: String) async -> [String] {
        guard (try? enforceCameraAllowed(entityId: entityId)) != nil else { return [] }
        let now = Self.nowMs()
        if let cached = capabilitiesCache[entityId], now - cached.0 < 300_000 {
            return cached.1
        }
        let result = (try? await call("camera/capabilities", extra: [
            "entity_id": .string(entityId),
        ]).objectValue?.strings("frontend_stream_types")) ?? []
        if !result.isEmpty {
            capabilitiesCache[entityId] = (now, result)
        }
        return result
    }

    public func cameraWebRtcClientConfig(entityId: String) async -> String {
        guard (try? enforceCameraAllowed(entityId: entityId)) != nil else { return "{}" }
        let now = Self.nowMs()
        if let cached = webrtcClientConfigCache[entityId], now - cached.0 < 300_000 {
            return cached.1
        }
        let result = (try? await call("camera/webrtc/get_client_config", extra: [
            "entity_id": .string(entityId),
        ]).encodedString()) ?? "{}"
        if result != "{}" {
            webrtcClientConfigCache[entityId] = (now, result)
        }
        return result
    }

    public func startWebRtcOffer(
        entityId: String,
        offerSdp: String,
        onEvent: @escaping @Sendable (JSONObject) -> Void
    ) async throws -> Int {
        try enforceCameraAllowed(entityId: entityId)
        let id = allocateId()
        eventSubs[id] = onEvent
        do {
            _ = try await sendAndAwait(id: id, payload: [
                "id": .int(Int64(id)),
                "type": .string("camera/webrtc/offer"),
                "entity_id": .string(entityId),
                "offer": .string(offerSdp),
            ], timeoutMs: 15_000)
            return id
        } catch {
            eventSubs.removeValue(forKey: id)
            throw error
        }
    }

    public func sendWebRtcCandidate(entityId: String, sessionId: String, candidateJson: String) async {
        guard (try? enforceCameraAllowed(entityId: entityId)) != nil else { return }
        guard let cand = try? JSONValue.parse(candidateJson) else { return }
        _ = try? await call("camera/webrtc/candidate", extra: [
            "entity_id": .string(entityId),
            "session_id": .string(sessionId),
            "candidate": cand,
        ])
    }

    public func unsubscribeWebRtc(subId: Int) {
        eventSubs.removeValue(forKey: subId)
        guard let conn = activeConnection else { return }
        let id = allocateId()
        let payload: JSONValue = .object([
            "id": .int(Int64(id)),
            "type": .string("unsubscribe_events"),
            "subscription": .int(Int64(subId)),
        ])
        if let text = try? payload.encodedString() {
            Task { try? await conn.send(text: text) }
        }
    }

    public func cameraStreamURL(entityId: String) async -> String? {
        guard (try? enforceCameraAllowed(entityId: entityId)) != nil else { return nil }
        guard let r = try? await call("camera/stream", extra: [
            "entity_id": .string(entityId),
            "format": .string("hls"),
        ]).objectValue, let path = r.str("url") else { return nil }
        let base = await endpoints.ha()
        if path.hasPrefix("http://") || path.hasPrefix("https://") {
            return Endpoints.isSameOrigin(path, base: base) ? path : nil
        }
        guard path.hasPrefix("/"), !path.hasPrefix("//") else { return nil }
        return "\(base)\(path)"
    }

    public func cameraStill(entityId: String) async throws -> Data {
        try enforceCameraAllowed(entityId: entityId)
        let base = await endpoints.ha()
        guard let url = URL(string: "\(base)/api/camera_proxy/\(entityId)") else {
            throw HaSocketError.invalidURL(base)
        }
        let tok = try await auth.token()
        let res = try await http.send(HAHTTPRequest(url: url, headers: ["Authorization": "Bearer \(tok)"]))
        guard res.isSuccessful else { throw HaSocketError.httpError(res.statusCode, "") }
        return res.data
    }

    // MARK: - Media, Calendar, Assist, Intercom & REST Helpers

    public func proxyImage(path: String) async throws -> Data {
        let trimmed = path.trimmingCharacters(in: .whitespacesAndNewlines)
        let lower = trimmed.lowercased()
        if trimmed.isEmpty || lower.hasPrefix("file://") || lower.hasPrefix("content://") {
            throw HaSocketError.invalidURL(trimmed)
        }
        let haBase = await endpoints.ha()
        let full: String
        if lower.hasPrefix("http://") || lower.hasPrefix("https://") {
            full = trimmed
        } else {
            guard trimmed.hasPrefix("/"), !trimmed.hasPrefix("//") else {
                throw HaSocketError.invalidURL(trimmed)
            }
            full = "\(haBase)\(trimmed)"
        }
        let sameOrigin = !haBase.isBlank && Endpoints.isSameOrigin(full, base: haBase)
        if !snapshot.isAdmin && isRestrictedOrChildSession() {
            let allowed = HouseControlProtocol.isRestrictedHaImagePathAllowed(full, sameOrigin: sameOrigin) { camId in
                (try? enforceCameraAllowed(entityId: camId)) != nil
            }
            if !allowed {
                throw HaSocketError.accessDenied("Restricted session cannot access image path")
            }
        }
        guard let url = URL(string: full) else { throw HaSocketError.invalidURL(full) }
        var headers: [String: String] = [:]
        // Attach HA Bearer token ONLY when the resolved URL strictly matches the configured HA origin.
        if sameOrigin {
            headers["Authorization"] = "Bearer \(try await auth.token())"
        }
        let res = try await http.send(HAHTTPRequest(url: url, headers: headers))
        guard res.isSuccessful else { throw HaSocketError.httpError(res.statusCode, "") }
        guard res.data.count <= 20 * 1024 * 1024 else {
            throw HaSocketError.httpError(413, "Image exceeds 20 MB limit")
        }
        return res.data
    }

    public func local(path: String) async throws -> JSONValue {
        let full = "\(await endpoints.ha())/local/\(path)"
        guard let url = URL(string: full) else { throw HaSocketError.invalidURL(full) }
        let res = try await http.send(HAHTTPRequest(url: url))
        guard res.isSuccessful else { throw HaSocketError.httpError(res.statusCode, "") }
        return try JSONValue.parse(res.data)
    }

    public func rest(path: String) async throws -> JSONValue {
        if !snapshot.isAdmin && isRestrictedOrChildSession() {
            throw HaSocketError.accessDenied("REST API access is restricted")
        }
        let full = "\(await endpoints.ha())/api/\(path)"
        guard let url = URL(string: full) else { throw HaSocketError.invalidURL(full) }
        let tok = try await auth.token()
        let res = try await http.send(HAHTTPRequest(url: url, headers: ["Authorization": "Bearer \(tok)"]))
        guard res.isSuccessful else { throw HaSocketError.httpError(res.statusCode, "") }
        return try JSONValue.parse(res.data)
    }

    public func fireEvent(eventType: String, data: JSONObject) async throws {
        if !snapshot.isAdmin && isRestrictedOrChildSession() && eventType != AppConfig.haIntercomEventType {
            throw HaSocketError.accessDenied("Custom events are restricted")
        }
        let full = "\(await endpoints.ha())/api/events/\(eventType)"
        guard let url = URL(string: full) else { throw HaSocketError.invalidURL(full) }
        let tok = try await auth.token()
        let body = try JSONValue.object(data).encodedData()
        let res = try await http.send(HAHTTPRequest(
            url: url,
            method: "POST",
            headers: [
                "Authorization": "Bearer \(tok)",
                "Content-Type": "application/json; charset=utf-8",
            ],
            body: body
        ))
        guard res.isSuccessful else {
            throw HaSocketError.httpError(res.statusCode, String(res.text.prefix(180)))
        }
    }

    public func setState(entityId: String, state: String, attributes: JSONObject) async throws {
        guard snapshot.isAdmin else { return }
        let full = "\(await endpoints.ha())/api/states/\(entityId)"
        guard let url = URL(string: full) else { throw HaSocketError.invalidURL(full) }
        let body = try JSONValue.object(["state": .string(state), "attributes": .object(attributes)]).encodedData()
        func attempt(_ tok: String) async throws -> HAHTTPResponse {
            try await http.send(HAHTTPRequest(
                url: url,
                method: "POST",
                headers: [
                    "Authorization": "Bearer \(tok)",
                    "Content-Type": "application/json; charset=utf-8",
                ],
                body: body
            ))
        }
        let first = try await attempt(try await auth.token())
        if first.statusCode == 401 {
            let hasLlat = await auth.hasLongLivedToken()
            if !hasLlat {
                await auth.invalidate()
                let retry = try await attempt(try await auth.token())
                guard retry.isSuccessful else {
                    throw HaSocketError.httpError(retry.statusCode, String(retry.text.prefix(180)))
                }
                return
            }
        }
        if !first.isSuccessful {
            throw HaSocketError.httpError(first.statusCode, String(first.text.prefix(180)))
        }
    }

    public func saveAutomation(id: String, config: JSONObject) async throws {
        guard snapshot.isAdmin else { throw HaSocketError.adminRequired }
        let full = "\(await endpoints.ha())/api/config/automation/config/\(id)"
        guard let url = URL(string: full) else { throw HaSocketError.invalidURL(full) }
        let tok = try await auth.token()
        let body = try JSONValue.object(config).encodedData()
        let res = try await http.send(HAHTTPRequest(
            url: url,
            method: "POST",
            headers: [
                "Authorization": "Bearer \(tok)",
                "Content-Type": "application/json; charset=utf-8",
            ],
            body: body
        ))
        guard res.isSuccessful else {
            throw HaSocketError.httpError(res.statusCode, String(res.text.prefix(180)))
        }
    }

    public func publishSensorState(entityId: String, state: String, attributes: JSONObject = [:]) async -> Bool {
        let isOwnLocationSensor = entityId.hasPrefix("sensor.house_console_") && entityId.hasSuffix("_location")
        guard snapshot.isAdmin || isOwnLocationSensor else { return false }
        do {
            let full = "\(await endpoints.ha())/api/states/\(entityId)"
            guard let url = URL(string: full) else { return false }
            let tok = try await auth.token()
            let body = try JSONValue.object(["state": .string(state), "attributes": .object(attributes)]).encodedData()
            let res = try await http.send(HAHTTPRequest(
                url: url,
                method: "POST",
                headers: ["Authorization": "Bearer \(tok)", "Content-Type": "application/json"],
                body: body
            ))
            return res.isSuccessful
        } catch {
            return false
        }
    }

    public func browseMedia(
        entityId: String,
        mediaContentType: String? = nil,
        mediaContentId: String? = nil
    ) async throws -> MediaBrowseItem? {
        try enforceServiceAllowed(domain: "media_player", service: "browse_media", entityIds: [entityId])
        var extra: JSONObject = ["entity_id": .string(entityId)]
        if let t = mediaContentType, !t.isBlank { extra["media_content_type"] = .string(t) }
        if let i = mediaContentId, !i.isBlank { extra["media_content_id"] = .string(i) }
        guard let res = try await call("media_player/browse_media", extra: extra).objectValue else { return nil }
        return Self.parseBrowseItem(res)
    }

    public func playMedia(entityId: String, mediaContentType: String, mediaContentId: String) async throws {
        try await callService(
            domain: "media_player",
            service: "play_media",
            entityId: entityId,
            data: [
                "media_content_type": .string(mediaContentType),
                "media_content_id": .string(mediaContentId),
            ]
        )
    }

    public func createCalendarEvent(
        calendarId: String,
        summary: String,
        start: String,
        end: String,
        allDay: Bool,
        location: String = "",
        description: String = ""
    ) async throws {
        var data: JSONObject = ["summary": .string(summary)]
        if allDay {
            data["start_date"] = .string(start)
            data["end_date"] = .string(end)
        } else {
            data["start_date_time"] = .string(start)
            data["end_date_time"] = .string(end)
        }
        if !location.isBlank { data["location"] = .string(location) }
        if !description.isBlank { data["description"] = .string(description) }
        try await callService(domain: "calendar", service: "create_event", entityId: calendarId, data: data)
    }

    public func runAssist(text: String) async throws -> AssistResult {
        if !snapshot.isAdmin && isRestrictedOrChildSession() {
            throw HaSocketError.accessDenied("Assist is restricted for this account")
        }
        let subId = allocateId()
        let box = AssistResultBox()
        eventSubs[subId] = { ev in
            switch ev.str("type") {
            case "intent-end":
                let resp = ev.obj("data")?.obj("intent_output")?.obj("response")
                let speech = resp?.obj("speech")?.obj("plain")?.str("speech")?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let rType = resp?.str("response_type") ?? ""
                let ok = rType != "error" && !speech.isEmpty
                box.complete(AssistResult(speech: speech.isBlank ? "Done" : speech, success: ok))
            case "error":
                let msg = ev.obj("data")?.str("message") ?? "Assist error"
                box.complete(AssistResult(speech: msg, success: false))
            case "run-end":
                box.complete(AssistResult(speech: "Done", success: true))
            default:
                break
            }
        }
        defer { eventSubs.removeValue(forKey: subId) }

        _ = try await sendAndAwait(id: subId, payload: [
            "id": .int(Int64(subId)),
            "type": .string("assist_pipeline/run"),
            "start_stage": .string("intent"),
            "end_stage": .string("intent"),
            "input": .object(["text": .string(text)]),
        ], timeoutMs: 8_000)

        return try await box.wait(timeoutMs: 12_000)
    }

    public func uploadLocalMedia(fileName: String, bytes: Data, mimeType: String = "audio/mp4") async throws -> String {
        let base = await endpoints.ha()
        guard let url = URL(string: "\(base)/api/media_source/local_source/upload") else {
            throw HaSocketError.invalidURL(base)
        }
        let boundary = "Boundary-\(UUID().uuidString)"
        var body = Data()
        body.append(Data("--\(boundary)\r\n".utf8))
        body.append(Data("Content-Disposition: form-data; name=\"media_content_id\"\r\n\r\n".utf8))
        body.append(Data("media-source://media_source/local/.\r\n".utf8))
        body.append(Data("--\(boundary)\r\n".utf8))
        body.append(Data("Content-Disposition: form-data; name=\"file\"; filename=\"\(fileName)\"\r\n".utf8))
        body.append(Data("Content-Type: \(mimeType)\r\n\r\n".utf8))
        body.append(bytes)
        body.append(Data("\r\n--\(boundary)--\r\n".utf8))

        let tok = try await auth.token()
        let res = try await http.send(HAHTTPRequest(
            url: url,
            method: "POST",
            headers: [
                "Authorization": "Bearer \(tok)",
                "Content-Type": "multipart/form-data; boundary=\(boundary)",
            ],
            body: body
        ))
        guard res.isSuccessful else {
            throw HaSocketError.httpError(res.statusCode, String(res.text.prefix(120)))
        }
        if let parsed = try? JSONValue.parse(res.data).objectValue?.str("media_content_id"), !parsed.isBlank {
            return parsed
        }
        return "media-source://media_source/local/\(fileName)"
    }

    public func resolveMediaURL(mediaContentId: String) async -> String? {
        guard let r = try? await call("media_source/resolve_media", extra: [
            "media_content_id": .string(mediaContentId),
        ]).objectValue, let path = r.str("url") else { return nil }
        let base = await endpoints.ha()
        if path.hasPrefix("http://") || path.hasPrefix("https://") {
            return Endpoints.isSameOrigin(path, base: base) ? path : nil
        }
        guard path.hasPrefix("/"), !path.hasPrefix("//") else { return nil }
        return "\(base)\(path)"
    }

    /// Resolves an intercom `media_content_id` only if it originates from HA local media storage
    /// and resolves to the configured Home Assistant origin (blocking untrusted external audio SSRF).
    public func resolveTrustedIntercomMediaURL(mediaContentId: String) async -> String? {
        let trimmed = mediaContentId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.hasPrefix("media-source://media_source/local/"),
              !trimmed.contains("..") else {
            return nil
        }
        guard let resolved = await resolveMediaURL(mediaContentId: trimmed) else { return nil }
        let haBase = await endpoints.ha()
        guard !haBase.isBlank, Endpoints.isSameOrigin(resolved, base: haBase) else {
            return nil
        }
        return resolved
    }

    public func trustedMediaAuthHeaders(for rawUrl: String) async -> [String: String] {
        let haBase = await endpoints.ha()
        guard !haBase.isBlank,
              Endpoints.isSameOrigin(rawUrl, base: haBase),
              let tok = try? await auth.token(),
              !tok.isBlank else {
            return [:]
        }
        return ["Authorization": "Bearer \(tok)"]
    }

    public func loadNvrClips(
        cameraEntityId: String,
        cameraName: String,
        pinnedFrigateUrl: String = "",
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        forceRefresh: Bool = false
    ) async -> [NvrEventClip] {
        await loadNvrClipsResult(
            cameraEntityId: cameraEntityId,
            cameraName: cameraName,
            pinnedFrigateUrl: pinnedFrigateUrl,
            nowMs: nowMs,
            forceRefresh: forceRefresh
        ).clips
    }

    public func loadNvrClipsResult(
        cameraEntityId: String,
        cameraName: String,
        pinnedFrigateUrl: String = "",
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        forceRefresh: Bool = false
    ) async -> NvrClipsLoadResult {
        guard (try? enforceCameraAllowed(entityId: cameraEntityId)) != nil else {
            return NvrClipsLoadResult(clips: [], error: "Camera access denied", hadSuccessfulSource: false)
        }
        let cacheKey = "\(cameraEntityId)|\(pinnedFrigateUrl.trimmingCharacters(in: .whitespacesAndNewlines))"
        if !forceRefresh, let cached = nvrClipCache[cacheKey], (nowMs - cached.loadedAtMs) < cached.ttlMs {
            return NvrClipsLoadResult(clips: cached.clips, error: nil, hadSuccessfulSource: true)
        }
        let haBase = await endpoints.ha()
        let camSlug = cameraEntityId.split(separator: ".", maxSplits: 1).last.map { String($0).lowercased() } ?? ""
        let afterSec = max(Int64(0), (nowMs - NvrTimelineMath.windowMs) / 1000)
        var byId: [String: NvrEventClip] = [:]
        var hadSuccess = false
        var firstError: String? = nil

        if !isRestrictedOrChildSession() {
            let encSlug = camSlug.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? camSlug
            let cleanPinned = AppConfig.normalizeUrl(pinnedFrigateUrl, defaultHttps: false)
            if !cleanPinned.isEmpty && (cleanPinned.lowercased().hasPrefix("https://") || Endpoints.isLocalAddress(cleanPinned)) {
                let eventsStr = "\(cleanPinned.trimmingCharacters(in: CharacterSet(charactersIn: "/")))/api/events?camera=\(encSlug)&limit=40&after=\(afterSec)"
                if let url = URL(string: eventsStr) {
                    do {
                        let resp = try await http.send(HAHTTPRequest(url: url, method: "GET", headers: [:], timeout: 8, followRedirects: false))
                        if resp.isSuccessful {
                            hadSuccess = true
                            let rawStr = resp.text
                            for clip in FrigateApiParser.parseEventsJson(rawStr, cameraEntityId: cameraEntityId, haBaseUrl: haBase, pinnedFrigateBaseUrl: cleanPinned, nowMs: nowMs) {
                                byId[clip.id] = clip
                            }
                        } else if firstError == nil {
                            firstError = "Frigate HTTP \(resp.statusCode)"
                        }
                    } catch {
                        if firstError == nil { firstError = error.localizedDescription }
                    }
                }
            }
            do {
                let rawVal = try await rest(path: "frigate/notifications/events?cameras=\(encSlug)&limit=40&after=\(afterSec)")
                hadSuccess = true
                if let rawStr = try? rawVal.encodedString() {
                    for clip in FrigateApiParser.parseEventsJson(rawStr, cameraEntityId: cameraEntityId, haBaseUrl: haBase, pinnedFrigateBaseUrl: cleanPinned, nowMs: nowMs) {
                        if byId[clip.id] == nil { byId[clip.id] = clip }
                    }
                }
            } catch {
                if firstError == nil { firstError = error.localizedDescription }
            }
        }
        let sourceRoots = ["media-source://frigate", "media-source://camera/\(camSlug)"]
        for rootId in sourceRoots {
            if rootId != "media-source://frigate" && !byId.isEmpty { break }
            do {
                if let res = try await call("media_source/browse_media", extra: ["media_content_id": .string(rootId)]).objectValue {
                    hadSuccess = true
                    let items = FrigateApiParser.collectMediaSourceItems(node: res, cameraSlug: camSlug, cameraName: cameraName)
                    for item in items.prefix(20) {
                        guard let resolved = await resolveMediaURL(mediaContentId: item.mediaId),
                              let safeClip = FrigateApiParser.normalizeClipUrl(resolved, haBaseUrl: haBase, pinnedFrigateBaseUrl: pinnedFrigateUrl) else { continue }
                        let safeThumb = item.thumb.flatMap { FrigateApiParser.normalizeClipUrl($0, haBaseUrl: haBase, pinnedFrigateBaseUrl: pinnedFrigateUrl) } ?? ""
                        let realStartMs = FrigateApiParser.extractMediaSourceEpochMs(mediaId: item.mediaId, title: item.title)
                        let realEndMs: Int64 = realStartMs > 0 ? realStartMs + 15_000 : 0
                        let clipId = Self.stableMediaSourceId(item.mediaId)
                        if byId[clipId] == nil {
                            byId[clipId] = NvrEventClip(
                                id: clipId,
                                cameraEntityId: cameraEntityId,
                                frigateCamera: camSlug,
                                label: item.title.isEmpty ? "Recorded Clip" : item.title,
                                kind: NvrTimelineMath.classifyLabel(item.title),
                                startMs: realStartMs,
                                endMs: realEndMs,
                                clipUrl: safeClip,
                                snapshotUrl: safeThumb,
                                source: "media_source"
                            )
                        }
                    }
                }
            } catch {
                if firstError == nil { firstError = error.localizedDescription }
            }
        }
        let sorted = byId.values.sorted { lhs, rhs in
            let l = lhs.startMs > 0 ? lhs.startMs : Int64.min
            let r = rhs.startMs > 0 ? rhs.startMs : Int64.min
            return l > r
        }
        if hadSuccess {
            if nvrClipCache.count >= 16, let firstKey = nvrClipCache.keys.first {
                nvrClipCache.removeValue(forKey: firstKey)
            }
            let ttl: Int64 = sorted.isEmpty ? 10_000 : 180_000
            nvrClipCache[cacheKey] = (loadedAtMs: nowMs, ttlMs: ttl, clips: sorted)
        }
        return NvrClipsLoadResult(
            clips: sorted,
            error: !hadSuccess ? (firstError ?? "Could not load recorded clips") : nil,
            hadSuccessfulSource: hadSuccess
        )
    }

    private static func stableMediaSourceId(_ mediaId: String) -> String {
        var hash: UInt64 = 14_695_981_039_346_656_037
        for b in mediaId.utf8 {
            hash ^= UInt64(b)
            hash &*= 1_099_511_628_211
        }
        return "ms_" + String(hash, radix: 16, uppercase: false)
    }

    public struct BroadcastDeliveryReport: Equatable, Sendable {
        public let succeededIds: [String]
        public let failedIds: [String: String]
        public var totalCount: Int { succeededIds.count + failedIds.count }
    }

    public func playMediaAnnounce(speakerIds: [String], mediaContentId: String, mimeType: String = "audio/mp4") async throws {
        guard !speakerIds.isEmpty else { throw HaSocketError.refused("No speakers available for announcement") }
        try await callService(
            domain: "media_player",
            service: "play_media",
            entityIds: speakerIds,
            data: [
                "media_content_id": .string(mediaContentId),
                "media_content_type": .string(mimeType),
                "announce": .bool(true),
            ],
            recordHabit: false,
            timeoutMs: 25_000
        )
    }

    @discardableResult
    public func broadcastMediaToSpeakers(
        speakerIds: [String],
        mediaContentId: String,
        mimeType: String = "audio/mp4",
        durationMs: Int64 = 5_000,
        broadcastVolume: Double? = nil,
        duckAndResume: Bool = true
    ) async throws -> BroadcastDeliveryReport {
        var targets: [String] = []
        for id in speakerIds where id.hasPrefix("media_player.") && !targets.contains(id) {
            targets.append(id)
        }
        guard !targets.isEmpty else { throw HaSocketError.refused("No speakers available for announcement") }

        var prevSnapshots: [String: (wasPlaying: Bool, prevVol: Double?)] = [:]
        for id in targets {
            let e = snapshot.entities[id]
            let wasPlaying = e?.state.caseInsensitiveCompare("playing") == .orderedSame
            prevSnapshots[id] = (wasPlaying, e?.double("volume_level"))
        }

        let clampedVol = broadcastVolume.map { min(max($0, 0.15), 1.0) }
        if let vol = clampedVol {
            for id in targets {
                _ = try? await callService(
                    domain: "media_player",
                    service: "volume_set",
                    entityId: id,
                    data: ["volume_level": .double(vol)],
                    recordHabit: false,
                    timeoutMs: 8_000
                )
            }
            try? await Task.sleep(nanoseconds: 180_000_000)
        }

        var succeeded: [String] = []
        var failed: [String: String] = [:]
        for id in targets {
            do {
                var data: JSONObject = [
                    "media_content_id": .string(mediaContentId),
                    "media_content_type": .string(mimeType),
                    "announce": .bool(true),
                ]
                if let vol = clampedVol {
                    data["extra"] = .object(["volume": .double(vol)])
                }
                try await callService(
                    domain: "media_player",
                    service: "play_media",
                    entityId: id,
                    data: data,
                    recordHabit: false,
                    timeoutMs: 25_000
                )
                succeeded.append(id)
            } catch {
                failed[id] = error.localizedDescription
            }
        }

        if !succeeded.isEmpty && (clampedVol != nil || duckAndResume) {
            let delayMs = min(max(durationMs + 2_400, 3_800), 65_000)
            let snapCopy = prevSnapshots
            let succCopy = succeeded
            Task { [weak self] in
                try? await Task.sleep(nanoseconds: UInt64(delayMs) * 1_000_000)
                guard let self else { return }
                await self.restoreSpeakersAfterBroadcast(
                    speakerIds: succCopy,
                    prevSnapshots: snapCopy,
                    restoredVolume: clampedVol != nil,
                    duckAndResume: duckAndResume
                )
            }
        }

        if succeeded.isEmpty {
            throw HaSocketError.refused(failed.values.first ?? "Speakers could not play announcement")
        }
        return BroadcastDeliveryReport(succeededIds: succeeded, failedIds: failed)
    }

    private func restoreSpeakersAfterBroadcast(
        speakerIds: [String],
        prevSnapshots: [String: (wasPlaying: Bool, prevVol: Double?)],
        restoredVolume: Bool,
        duckAndResume: Bool
    ) async {
        for id in speakerIds {
            guard let prev = prevSnapshots[id] else { continue }
            if restoredVolume, let prevVol = prev.prevVol {
                _ = try? await callService(
                    domain: "media_player",
                    service: "volume_set",
                    entityId: id,
                    data: ["volume_level": .double(min(max(prevVol, 0.0), 1.0))],
                    recordHabit: false,
                    timeoutMs: 8_000
                )
            }
            if duckAndResume, prev.wasPlaying {
                let st = snapshot.entities[id]?.state.lowercased() ?? ""
                if st == "paused" || st == "idle" {
                    _ = try? await callService(
                        domain: "media_player",
                        service: "media_play",
                        entityId: id,
                        recordHabit: false,
                        timeoutMs: 8_000
                    )
                }
            }
        }
    }

    public func speakTts(
        speakerIds: [String],
        message: String,
        ttsEntityId: String? = nil,
        broadcastVolume: Double? = nil,
        duckAndResume: Bool = true
    ) async throws {
        guard !speakerIds.isEmpty else { throw HaSocketError.refused("No speakers available for announcement") }
        guard !message.isBlank else { return }

        var prevSnapshots: [String: (wasPlaying: Bool, prevVol: Double?)] = [:]
        for id in speakerIds {
            let e = snapshot.entities[id]
            prevSnapshots[id] = (e?.state.caseInsensitiveCompare("playing") == .orderedSame, e?.double("volume_level"))
        }
        let clampedVol = broadcastVolume.map { min(max($0, 0.15), 1.0) }
        if let vol = clampedVol {
            for id in speakerIds {
                _ = try? await callService(
                    domain: "media_player",
                    service: "volume_set",
                    entityId: id,
                    data: ["volume_level": .double(vol)],
                    recordHabit: false,
                    timeoutMs: 8_000
                )
            }
            try? await Task.sleep(nanoseconds: 180_000_000)
        }

        if let ttsEntityId, !ttsEntityId.isBlank {
            let playersJson: JSONValue = speakerIds.count == 1
                ? .string(speakerIds[0])
                : .array(speakerIds.map { .string($0) })
            try await callService(
                domain: "tts",
                service: "speak",
                entityId: ttsEntityId,
                data: [
                    "media_player_entity_id": playersJson,
                    "message": .string(message),
                    "cache": .bool(false),
                ],
                recordHabit: false,
                timeoutMs: 25_000
            )
        } else {
            let targetVal: JSONValue = speakerIds.count == 1
                ? .string(speakerIds[0])
                : .array(speakerIds.map { .string($0) })
            let legacyData: JSONObject = [
                "entity_id": targetVal,
                "message": .string(message),
            ]
            do {
                try await service(domain: "tts", service: "cloud_say", data: legacyData, recordHabit: false, timeoutMs: 25_000)
            } catch {
                do {
                    try await service(domain: "tts", service: "google_translate_say", data: legacyData, recordHabit: false, timeoutMs: 25_000)
                } catch {
                    throw HaSocketError.refused("No Text-to-Speech integration configured in Home Assistant")
                }
            }
        }

        if clampedVol != nil || duckAndResume {
            let estMs = min(max(Int64(2_600 + message.count * 75), 3_500), 18_000)
            let snapCopy = prevSnapshots
            let idsCopy = speakerIds
            Task { [weak self] in
                try? await Task.sleep(nanoseconds: UInt64(estMs) * 1_000_000)
                guard let self else { return }
                await self.restoreSpeakersAfterBroadcast(
                    speakerIds: idsCopy,
                    prevSnapshots: snapCopy,
                    restoredVolume: clampedVol != nil,
                    duckAndResume: duckAndResume
                )
            }
        }
    }

    // MARK: - Disk Cache (`ha-cache.json`)

    private func scheduleCacheSave() {
        guard let cacheFileURL else { return }
        if let saveTask, !saveTask.isCancelled { return }
        saveTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 90_000_000_000)
            guard !Task.isCancelled, let self else { return }
            let snap = await self.snapshotForCacheWrite()
            await self.clearSaveTask()
            guard !snap.entities.isEmpty else { return }
            await Task.detached(priority: .utility) {
                Self.writeCacheSnapshot(snap, to: cacheFileURL)
            }.value
        }
    }

    private func snapshotForCacheWrite() -> HaStateSnapshot { snapshot }

    private func clearSaveTask() { saveTask = nil }

    private static func writeCacheSnapshot(_ snap: HaStateSnapshot, to fileURL: URL) {
        guard !snap.entities.isEmpty else { return }
        var entsObj: JSONObject = Dictionary(minimumCapacity: snap.entities.count)
        for (id, e) in snap.entities {
            entsObj[id] = .object([
                "s": .string(e.state),
                "a": .object(e.attrs),
                "lc": .double(e.lastChanged),
            ])
        }
        let areasArr: [JSONValue] = snap.areas.map { a in
            var obj: JSONObject = ["id": .string(a.id), "n": .string(a.name), "l": .int(Int64(a.floorLevel))]
            if let f = a.floor { obj["f"] = .string(f) }
            if let i = a.icon { obj["i"] = .string(i) }
            return .object(obj)
        }
        let areaOfObj = snap.areaOf.mapValues { JSONValue.string($0) }
        let devicesObj = snap.deviceOf.mapValues { d -> JSONValue in
            var obj: JSONObject = ["n": .string(d.name)]
            if let m = d.model { obj["m"] = .string(m) }
            if let k = d.manufacturer { obj["k"] = .string(k) }
            return .object(obj)
        }
        let hiddenArr = snap.hiddenIds.map { JSONValue.string($0) }
        let root: JSONValue = .object([
            "entities": .object(entsObj),
            "areas": .array(areasArr),
            "areaOf": .object(areaOfObj),
            "devices": .object(devicesObj),
            "hidden": .array(hiddenArr),
            "homeTimeZoneId": .string(snap.homeTimeZoneId),
        ])
        if let data = try? root.encodedData() {
            let tmp = fileURL.appendingPathExtension("tmp")
            try? data.write(to: tmp, options: .atomic)
            _ = try? FileManager.default.removeItem(at: fileURL)
            try? FileManager.default.moveItem(at: tmp, to: fileURL)
        }
    }

    private static func loadCacheSync(from fileURL: URL) -> HaStateSnapshot? {
        guard let data = try? Data(contentsOf: fileURL),
              let root = try? JSONValue.parse(data).objectValue,
              let entsObj = root.obj("entities"),
              !entsObj.isEmpty else {
            return nil
        }
        var ents: [String: Entity] = [:]
        for (id, v) in entsObj {
            guard let o = v.objectValue else { continue }
            ents[id] = Entity(
                id: id,
                state: o.str("s") ?? "unknown",
                attrs: o.obj("a") ?? [:],
                lastChanged: o.double("lc") ?? 0.0
            )
        }
        let areas: [Area] = (root.arr("areas") ?? []).compactMap { el in
            guard let o = el.objectValue, let id = o.str("id") else { return nil }
            return Area(
                id: id,
                name: o.str("n") ?? id,
                floor: o.str("f"),
                icon: o.str("i"),
                floorLevel: o.int("l") ?? 0
            )
        }
        var areaOf: [String: String] = [:]
        if let ao = root.obj("areaOf") {
            for (k, v) in ao {
                if let s = v.stringValue { areaOf[k] = s }
            }
        }
        var devices: [String: HaDevice] = [:]
        if let devs = root.obj("devices") {
            for (k, v) in devs {
                guard let o = v.objectValue else { continue }
                devices[k] = HaDevice(name: o.str("n") ?? "", model: o.str("m"), manufacturer: o.str("k"))
            }
        }
        let hidden = Set((root.arr("hidden") ?? []).compactMap(\.stringValue))
        let tzId = root.str("homeTimeZoneId")?.nilIfBlank ?? TimeZone.current.identifier
        return HaStateSnapshot(
            link: .offline,
            entities: ents,
            areas: areas,
            areaOf: areaOf,
            deviceOf: devices,
            hiddenIds: hidden,
            homeTimeZoneId: tzId
        )
    }

    // MARK: - Pure Parsers (Unit-Tested)

    public static func resolveEntityLabels(
        labelRegistry: [JSONObject],
        deviceRegistry: [JSONObject],
        entityRegistry: [JSONObject]
    ) -> [String: Set<String>] {
        var labelTokens: [String: Set<String>] = [:]
        for l in labelRegistry {
            guard let rawId = l.strictStr("label_id") else { continue }
            let id = rawId.trimmingCharacters(in: .whitespacesAndNewlines)
            var set: Set<String> = [id.lowercased()]
            if let name = l.strictStr("name")?.trimmingCharacters(in: .whitespacesAndNewlines), !name.isEmpty {
                set.insert(name.lowercased())
            }
            labelTokens[id] = set
        }
        func expand(_ rawIds: [String]) -> Set<String> {
            var set: Set<String> = []
            for id in rawIds {
                let clean = id.trimmingCharacters(in: .whitespacesAndNewlines)
                if clean.isEmpty { continue }
                set.insert(clean.lowercased())
                if let tokens = labelTokens[clean] {
                    set.formUnion(tokens)
                }
            }
            return set
        }
        func strictStringArray(_ obj: JSONObject, _ key: String) -> [String] {
            obj.arr(key)?.compactMap(\.strictStringValue) ?? []
        }

        var devLabels: [String: Set<String>] = [:]
        for d in deviceRegistry {
            guard let did = d.strictStr("id") else { continue }
            let exp = expand(strictStringArray(d, "labels"))
            if !exp.isEmpty {
                devLabels[did] = exp
            }
        }

        var out: [String: Set<String>] = [:]
        for e in entityRegistry {
            guard let eid = e.strictStr("entity_id") ?? e.strictStr("ei") else { continue }
            let ownRaw = strictStringArray(e, "labels") + strictStringArray(e, "lb")
            let own = expand(ownRaw)
            let devId = e.strictStr("device_id") ?? e.strictStr("di")
            let fromDev = devId.flatMap { devLabels[$0] } ?? []
            let combined = own.union(fromDev)
            if !combined.isEmpty {
                out[eid] = combined
            }
        }
        return out
    }

    public static func parseIntercomEvent(_ ev: JSONObject) -> IntercomEvent? {
        let d = ev.obj("data") ?? ev
        let msg = d.str("message")?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let mediaId = d.str("media_content_id")?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfBlank
        if msg.isEmpty && mediaId == nil { return nil }
        let ts = d.int64("timestamp") ?? nowMs()
        return IntercomEvent(
            id: d.str("id")?.nilIfBlank ?? "\(ts)",
            sender: d.str("sender")?.nilIfBlank ?? "House Console",
            senderId: d.str("sender_id") ?? "",
            target: d.str("target")?.nilIfBlank ?? "all",
            message: msg,
            mediaContentId: mediaId,
            timestamp: ts
        )
    }

    private static func parseBrowseItem(_ o: JSONObject) -> MediaBrowseItem {
        MediaBrowseItem(
            title: o.str("title") ?? "",
            mediaClass: o.str("media_class") ?? "",
            mediaContentType: o.str("media_content_type") ?? "",
            mediaContentId: o.str("media_content_id") ?? "",
            canPlay: o.bool("can_play") == true,
            canExpand: o.bool("can_expand") == true,
            thumbnail: o.str("thumbnail")?.nilIfBlank,
            children: (o.arr("children") ?? []).compactMap { $0.objectValue.map(parseBrowseItem) }
        )
    }

    private static func isValidAudioData(_ data: Data) -> Bool {
        guard data.count >= 12 else { return false }
        let b = [UInt8](data.prefix(12))
        // ISO BMFF / M4A ('ftyp' at offset 4)
        if b[4] == 0x66 && b[5] == 0x74 && b[6] == 0x79 && b[7] == 0x70 { return true }
        // OggS
        if b[0] == 0x4F && b[1] == 0x67 && b[2] == 0x67 && b[3] == 0x53 { return true }
        // RIFF WAV
        if b[0] == 0x52 && b[1] == 0x49 && b[2] == 0x46 && b[3] == 0x46 { return true }
        // ID3 MP3 or ADTS AAC sync
        if b[0] == 0x49 && b[1] == 0x44 && b[2] == 0x33 { return true }
        if b[0] == 0xFF && (b[1] & 0xF0) == 0xF0 { return true }
        return false
    }

    private static func nowMs() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }

    private static func iso8601(ms: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(ms) / 1000.0)
        return DomainFormatterCache.shared.formatISO8601(date, fractional: true)
    }
}

private final class AssistResultBox: @unchecked Sendable {
    private let lock = NSLock()
    private var value: AssistResult?
    private var continuation: CheckedContinuation<AssistResult, Error>?

    func complete(_ result: AssistResult) {
        lock.lock()
        if value != nil {
            lock.unlock()
            return
        }
        value = result
        let cont = continuation
        continuation = nil
        lock.unlock()
        cont?.resume(returning: result)
    }

    func wait(timeoutMs: UInt64) async throws -> AssistResult {
        let timer = Task { [weak self] in
            try? await Task.sleep(nanoseconds: timeoutMs * 1_000_000)
            if !Task.isCancelled {
                self?.failTimeout()
            }
        }
        defer { timer.cancel() }
        return try await withCheckedThrowingContinuation { cont in
            lock.lock()
            if let existing = value {
                lock.unlock()
                cont.resume(returning: existing)
            } else {
                continuation = cont
                lock.unlock()
            }
        }
    }

    private func failTimeout() {
        lock.lock()
        let cont = continuation
        continuation = nil
        lock.unlock()
        cont?.resume(throwing: HaSocketError.timeout)
    }
}
