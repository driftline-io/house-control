import XCTest
@testable import HouseCore

private final class MockHTTPTransport: HAHTTPTransport, @unchecked Sendable {
    private let handler: @Sendable (HAHTTPRequest) throws -> HAHTTPResponse

    init(_ handler: @escaping @Sendable (HAHTTPRequest) throws -> HAHTTPResponse) {
        self.handler = handler
    }

    func send(_ request: HAHTTPRequest) async throws -> HAHTTPResponse {
        try handler(request)
    }
}

private final class MockWebSocketConnection: HAWebSocketConnection, @unchecked Sendable {
    private let lock = NSLock()
    private var incomingQueue: [String] = []
    private var receiveContinuation: CheckedContinuation<String, Error>?
    private var closed = false
    private(set) var sentMessages: [String] = []
    var onSend: (@Sendable (String, MockWebSocketConnection) -> Void)?

    func enqueue(_ text: String) {
        lock.lock()
        if let cont = receiveContinuation {
            receiveContinuation = nil
            lock.unlock()
            cont.resume(returning: text)
        } else {
            incomingQueue.append(text)
            lock.unlock()
        }
    }

    func send(text: String) async throws {
        let cb: (@Sendable (String, MockWebSocketConnection) -> Void)? = lock.withLock {
            sentMessages.append(text)
            return onSend
        }
        cb?(text, self)
    }

    func receiveText() async throws -> String {
        try await withCheckedThrowingContinuation { cont in
            lock.lock()
            if closed {
                lock.unlock()
                cont.resume(throwing: URLError(.networkConnectionLost))
                return
            }
            if !incomingQueue.isEmpty {
                let first = incomingQueue.removeFirst()
                lock.unlock()
                cont.resume(returning: first)
            } else {
                receiveContinuation = cont
                lock.unlock()
            }
        }
    }

    func ping() async throws {}

    func close() {
        lock.lock()
        closed = true
        let cont = receiveContinuation
        receiveContinuation = nil
        lock.unlock()
        cont?.resume(throwing: URLError(.cancelled))
    }
}

private final class MockWebSocketTransport: HAWebSocketTransport, @unchecked Sendable {
    let connection: MockWebSocketConnection

    init(connection: MockWebSocketConnection) {
        self.connection = connection
    }

    func connect(url: URL) async throws -> HAWebSocketConnection {
        connection
    }
}

final class HaSocketAndAuthTests: XCTestCase {
    func testAuthLongLivedTokenAndTestConnection() async throws {
        let http = MockHTTPTransport { req in
            XCTAssertEqual(req.headers["Authorization"], "Bearer my-llat")
            let data = Data(#"{"location_name":"Sydney House"}"#.utf8)
            return HAHTTPResponse(statusCode: 200, data: data)
        }
        let secrets = InMemorySecretStore()
        let configStore = AppConfigStore(store: InMemoryKeyValueStore())
        let auth = HaAuth(http: http, secrets: secrets, configStore: configStore)

        let res = await auth.testConnection(baseURL: "192.168.1.50:8123/", token: " my-llat ")
        switch res {
        case .success(let name): XCTAssertEqual(name, "Sydney House")
        case .failure(let err): XCTFail("Expected success, got \(err)")
        }

        await auth.saveLongLivedToken(" my-llat ")
        let signedIn = await auth.signedIn
        XCTAssertTrue(signedIn)
        let tok = try await auth.token()
        XCTAssertEqual(tok, "my-llat")

        await auth.signOut()
        let afterSignOut = await auth.signedIn
        XCTAssertFalse(afterSignOut)
    }

    func testEndpointsLanFailoverToRemote() async {
        let store = AppConfigStore(store: InMemoryKeyValueStore())
        store.save(AppConfig(
            haLocalUrl: "http://192.168.1.50:8123",
            haRemoteUrl: "https://ha.example.com",
            enable3d: true,
            houseLocalUrl: "http://192.168.1.50:7420",
            houseRemoteUrl: "https://r.example.com"
        ))

        let lanOkHttp = MockHTTPTransport { req in
            XCTAssertEqual(req.url.absoluteString, "http://192.168.1.50:8123/manifest.json")
            let manifest = Data(#"{"name":"Home Assistant","short_name":"Assistant","start_url":"/"}"#.utf8)
            return HAHTTPResponse(statusCode: 200, data: manifest, headers: ["Content-Type": "application/json"])
        }
        let epLan = Endpoints(configStore: store, http: lanOkHttp)
        let haUrlLan = await epLan.ha()
        let houseUrlLan = await epLan.house()
        XCTAssertEqual(haUrlLan, "http://192.168.1.50:8123")
        XCTAssertEqual(houseUrlLan, "http://192.168.1.50:7420")

        let lanFailHttp = MockHTTPTransport { _ in
            throw URLError(.timedOut)
        }
        let epRemote = Endpoints(configStore: store, http: lanFailHttp)
        let haUrlRemote = await epRemote.ha()
        let houseUrlRemote = await epRemote.house()
        XCTAssertEqual(haUrlRemote, "https://ha.example.com")
        XCTAssertEqual(houseUrlRemote, "https://r.example.com")
    }

    func testResolveEntityLabelsAndIntercomParsing() throws {
        let labels: [JSONObject] = [
            ["label_id": "outdoor_lights", "name": "Outdoor Lights"],
        ]
        let devices: [JSONObject] = [
            ["id": "dev1", "labels": ["outdoor_lights"]],
        ]
        let entities: [JSONObject] = [
            ["entity_id": "light.porch", "device_id": "dev1", "labels": ["Front"]],
        ]
        let resolved = HaSocket.resolveEntityLabels(labelRegistry: labels, deviceRegistry: devices, entityRegistry: entities)
        XCTAssertEqual(resolved["light.porch"], Set(["front", "outdoor_lights", "outdoor lights"]))

        let ev = HaSocket.parseIntercomEvent([
            "data": [
                "id": "msg-1",
                "sender": "Kitchen Tablet",
                "sender_id": "tab1",
                "target": "all",
                "message": "Dinner is ready!",
                "timestamp": 1_733_000_000_000,
            ],
        ])
        XCTAssertEqual(ev?.sender, "Kitchen Tablet")
        XCTAssertEqual(ev?.message, "Dinner is ready!")
        XCTAssertNil(HaSocket.parseIntercomEvent(["data": ["message": "   "]]))
    }

    func testWebSocketHandshakeAndCompressedEntityStream() async throws {
        let store = AppConfigStore(store: InMemoryKeyValueStore())
        store.save(AppConfig(haLocalUrl: "http://192.168.1.50:8123", setupComplete: true))
        let secrets = InMemorySecretStore(["ha-llat": "secret-token"])
        let http = MockHTTPTransport { _ in HAHTTPResponse(statusCode: 200, data: Data()) }
        let auth = HaAuth(http: http, secrets: secrets, configStore: store)
        let endpoints = Endpoints(configStore: store, http: http)

        let conn = MockWebSocketConnection()
        conn.onSend = { text, ws in
            guard let obj = try? JSONValue.parse(text).objectValue else { return }
            let type = obj.str("type")
            let id = obj.int("id")
            switch type {
            case "auth":
                if obj.str("access_token") == "secret-token" {
                    ws.enqueue(#"{"type":"auth_ok"}"#)
                }
            case "auth/current_user":
                ws.enqueue(#"{"id":\#(id!),"type":"result","success":true,"result":{"id":"u1","name":"Alex","is_admin":true,"is_owner":true}}"#)
            case "get_config":
                ws.enqueue(#"{"id":\#(id!),"type":"result","success":true,"result":{"time_zone":"Australia/Sydney"}}"#)
            case "subscribe_entities":
                ws.enqueue(#"{"id":\#(id!),"type":"result","success":true,"result":null}"#)
                ws.enqueue(#"{"id":\#(id!),"type":"event","event":{"a":{"light.kitchen":{"s":"on","a":{"friendly_name":"Kitchen","brightness":200},"lc":10.0}}}}"#)
            case "lovelace/config":
                ws.enqueue(#"{"id":\#(id!),"type":"result","success":false,"error":{"message":"not found"}}"#)
            case "config/floor_registry/list":
                ws.enqueue(#"{"id":\#(id!),"type":"result","success":true,"result":[{"floor_id":"ground","name":"Ground","level":0}]}"#)
            case "config/area_registry/list":
                ws.enqueue(#"{"id":\#(id!),"type":"result","success":true,"result":[{"area_id":"kitchen","name":"Kitchen","floor_id":"ground"}]}"#)
            case "config/device_registry/list", "config/label_registry/list", "config/entity_registry/list":
                ws.enqueue(#"{"id":\#(id!),"type":"result","success":true,"result":[]}"#)
            case "config/entity_registry/list_for_display":
                ws.enqueue(#"{"id":\#(id!),"type":"result","success":true,"result":{"entities":[{"ei":"light.kitchen","ai":"kitchen"}]}}"#)
            case "subscribe_events":
                ws.enqueue(#"{"id":\#(id!),"type":"result","success":true,"result":null}"#)
            default:
                if let id {
                    ws.enqueue(#"{"id":\#(id),"type":"result","success":true,"result":{}}"#)
                }
            }
        }

        let socket = HaSocket(
            http: http,
            wsTransport: MockWebSocketTransport(connection: conn),
            auth: auth,
            endpoints: endpoints
        )
        await socket.start()
        conn.enqueue(#"{"type":"auth_required"}"#)

        // Wait briefly for handshake & registry population
        for _ in 0..<40 {
            let snap = await socket.snapshot
            if snap.link == .online && snap.entities["light.kitchen"] != nil && !snap.areas.isEmpty {
                break
            }
            try await Task.sleep(nanoseconds: 25_000_000)
        }

        let snap = await socket.snapshot
        XCTAssertEqual(snap.link, .online)
        XCTAssertEqual(snap.currentUser?.name, "Alex")
        XCTAssertTrue(snap.isAdmin)
        XCTAssertEqual(snap.homeTimeZoneId, "Australia/Sydney")
        XCTAssertEqual(snap.homeTimeZone.identifier, "Australia/Sydney")
        XCTAssertEqual(snap.entities["light.kitchen"]?.state, "on")
        XCTAssertEqual(snap.entities["light.kitchen"]?.int("brightness"), 200)
        XCTAssertEqual(snap.areas.first?.name, "Kitchen")
        XCTAssertEqual(snap.areaOf["light.kitchen"], "kitchen")

        await socket.stop()
    }

    func testCurveInterpolatorWrapAround() {
        let pts = KioskCurveConfig.defaultBrightnessPoints()
        XCTAssertEqual(CurveInterpolator.evaluate(points: pts, minuteOfDay: 0), 12)
        XCTAssertEqual(CurveInterpolator.evaluate(points: pts, minuteOfDay: 13 * 60), 95)
        XCTAssertEqual(CurveInterpolator.evaluate(points: pts, minuteOfDay: 23 * 60), 15)
    }

    func testBlankFriendlyNameFallsBackToSlug() {
        let e = Entity(id: "light.front_porch", state: "on", attrs: ["friendly_name": .string("   ")])
        XCTAssertEqual(e.name, "front porch")
    }

    func testSecurityAuditHardeningChecks() async throws {
        // 1. Local address checks reject non-IPv6 fc/fd public hostnames while accepting IPv6 ULA/link-local
        XCTAssertTrue(Endpoints.isLocalAddress("http://[fd12:3456:789a::1]:8123"))
        XCTAssertTrue(Endpoints.isLocalAddress("http://[fe80::1]:8123"))
        XCTAssertFalse(Endpoints.isLocalAddress("http://fd-ha.example.com:8123"))
        XCTAssertFalse(Endpoints.isLocalAddress("http://fc-edge.example.net"))

        // 2. isTrustedCompanionOrigin allows configured HTTPS origins and rejects unconfigured/insecure/spoofed URLs
        let store = AppConfigStore(store: InMemoryKeyValueStore(), secrets: InMemorySecretStore())
        store.save(AppConfig(
            haRemoteUrl: "https://ha.example.com"
        ))
        let endpoints = Endpoints(configStore: store)
        let haTrusted = await endpoints.isTrustedCompanionOrigin("https://ha.example.com/api/states")
        let httpRejected = await endpoints.isTrustedCompanionOrigin("http://ha.example.com/api/states")
        let spoofRejected = await endpoints.isTrustedCompanionOrigin("https://user:pass@ha.example.com/api/states")
        let thirdPartyTrusted = await endpoints.isTrustedCompanionOrigin("https://unconfigured.example.com/api/states")
        XCTAssertTrue(haTrusted)
        XCTAssertFalse(httpRejected)
        XCTAssertFalse(spoofRejected)
        XCTAssertFalse(thirdPartyTrusted)

        // 3. sanitizedForSharedSync and exportJson keep Guest Wi-Fi password out of shared storage
        store.update { cfg in
            cfg.entities.guestStay = GuestStayConfig(enabled: true, wifiSsid: "Guest", wifiPassword: "secret-wifi-pass")
        }
        XCTAssertEqual(store.current.entities.guestStay.wifiPassword, "secret-wifi-pass")
        XCTAssertEqual(store.current.toSharedHomeConfig().entities.guestStay.wifiPassword, "")
        XCTAssertFalse(store.exportJson().contains("secret-wifi-pass"))

        // 4. Tab-only access policies block unrelated controllable entities, locks & cameras
        let tabPolicy = UserAccessPolicy(
            userId: "u_roommate",
            displayName: "Roommate",
            enabled: true,
            allowedTabs: ["Family", "Calendar"]
        )
        let ents = [
            "lock.front": Entity(id: "lock.front", state: "locked"),
            "camera.porch": Entity(id: "camera.porch", state: "idle"),
            "light.kitchen": Entity(id: "light.kitchen", state: "on"),
            "person.maya": Entity(id: "person.maya", state: "home"),
        ]
        let filtered = UserAccessControl.filterEntities(ents, areaOf: ["light.kitchen": "kitchen"], policy: tabPolicy)
        XCTAssertNil(filtered["lock.front"])
        XCTAssertNil(filtered["camera.porch"])
        XCTAssertNil(filtered["light.kitchen"])
        XCTAssertNotNil(filtered["person.maya"])

        // 5. Legacy 15->7 Space migration never escalates Lights->Covers, Network->Security, or Energy->Cars
        let lightsOnly = UserAccessPolicy(userId: "u_l", allowedTabs: ["Lights"])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: lightsOnly), [SpaceMigration.spaceRooms])
        XCTAssertEqual(UserAccessControl.allowedSubViews(policy: lightsOnly), [SpaceMigration.subviewLights])
        XCTAssertFalse(UserAccessControl.isSubViewAllowed(SpaceMigration.subviewCovers, policy: lightsOnly))

        let netOnly = UserAccessPolicy(userId: "u_n", allowedTabs: ["Network"])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: netOnly), [SpaceMigration.spaceSecurity])
        XCTAssertEqual(UserAccessControl.allowedSubViews(policy: netOnly), [SpaceMigration.subviewNetwork])
        XCTAssertNil(UserAccessControl.filterEntities(ents, areaOf: [:], policy: netOnly)["lock.front"])
        XCTAssertNil(UserAccessControl.filterEntities(ents, areaOf: [:], policy: netOnly)["camera.porch"])

        let unknown = UserAccessPolicy(userId: "u_u", allowedTabs: ["UnknownTab99"])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: unknown), [SpaceMigration.spaceHome])
        XCTAssertTrue(UserAccessControl.allowedSubViews(policy: unknown).isEmpty)
        XCTAssertNil(UserAccessControl.filterEntities(ents, areaOf: ["light.kitchen": "kitchen"], policy: unknown)["light.kitchen"])

        // Overview-only or Rooms-only must NOT escalate to locks/cameras/EVs/wildcard domains, and Watch follows sub-views
        let overviewOnly = UserAccessPolicy(userId: "u_ov", allowedTabs: ["Overview"])
        let homeEnts: [String: Entity] = [
            "light.hall": Entity(id: "light.hall", state: "on", attrs: ["friendly_name": .string("Hall")]),
            "switch.boiler": Entity(id: "switch.boiler", state: "off", attrs: ["friendly_name": .string("Boiler")]),
            "lock.front": Entity(id: "lock.front", state: "locked", attrs: ["friendly_name": .string("Front")]),
            "camera.porch": Entity(id: "camera.porch", state: "idle", attrs: ["friendly_name": .string("Porch")]),
        ]
        let ovFiltered = UserAccessControl.filterEntities(homeEnts, areaOf: ["light.hall": "hall", "switch.boiler": "hall"], policy: overviewOnly)
        XCTAssertNil(ovFiltered["light.hall"])
        XCTAssertNil(ovFiltered["switch.boiler"])
        XCTAssertNil(ovFiltered["lock.front"])
        XCTAssertNil(ovFiltered["camera.porch"])

        let v2LightsOnly = UserAccessPolicy(userId: "u_v2", allowedTabs: [], allowedAreaIds: [], allowedEntitiesByArea: [:], uiMode: "", hideExactGps: false, expiresAtMs: 0, schemaVersion: 2, allowedSubViews: ["lights"])
        XCTAssertTrue(UserAccessControl.isTabNameAllowed("Areas", policy: v2LightsOnly))
        XCTAssertFalse(UserAccessControl.isTabNameAllowed("Security", policy: v2LightsOnly))
        XCTAssertFalse(UserAccessControl.isTabNameAllowed("Energy", policy: v2LightsOnly))
        XCTAssertNil(UserAccessControl.filterEntities(homeEnts, areaOf: ["light.hall": "hall", "switch.boiler": "hall"], policy: v2LightsOnly)["switch.boiler"])
        XCTAssertNotNil(UserAccessControl.filterEntities(homeEnts, areaOf: ["light.hall": "hall", "switch.boiler": "hall"], policy: v2LightsOnly)["light.hall"])

        let climateOnly = UserAccessPolicy(userId: "u_clim", allowedTabs: ["Climate"])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: climateOnly), [SpaceMigration.spaceRooms])
        XCTAssertEqual(UserAccessControl.allowedSubViews(policy: climateOnly), [SpaceMigration.subviewClimate])
        XCTAssertTrue(UserAccessControl.isTabNameAllowed("Areas", policy: climateOnly))
        XCTAssertFalse(UserAccessControl.isSubViewAllowed(SpaceMigration.subviewLights, policy: climateOnly))
        XCTAssertFalse(UserAccessControl.isSubViewAllowed(SpaceMigration.subviewCovers, policy: climateOnly))
        XCTAssertFalse(UserAccessControl.isSubViewAllowed(SpaceMigration.subviewWeather, policy: climateOnly))

        let weatherOnly = UserAccessPolicy(userId: "u_wx", allowedTabs: ["Weather"])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: weatherOnly), [SpaceMigration.spaceWeather])
        XCTAssertEqual(UserAccessControl.allowedSubViews(policy: weatherOnly), [SpaceMigration.subviewWeather])

        let preUpgradeBoth = UserAccessPolicy(userId: "u_v2_both", allowedTabs: ["Climate"], schemaVersion: 2, allowedSubViews: ["climate", "weather"])
        XCTAssertEqual(UserAccessControl.allowedSubViews(policy: preUpgradeBoth), [SpaceMigration.subviewClimate, SpaceMigration.subviewWeather])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: preUpgradeBoth), [SpaceMigration.spaceRooms, SpaceMigration.spaceWeather])

        let preUpgradeWx = UserAccessPolicy(userId: "u_v2_wx", allowedTabs: ["Climate"], schemaVersion: 2, allowedSubViews: ["weather"])
        XCTAssertEqual(UserAccessControl.allowedSubViews(policy: preUpgradeWx), [SpaceMigration.subviewWeather])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: preUpgradeWx), [SpaceMigration.spaceWeather])

        let carsOnly = UserAccessPolicy(userId: "u_cars", allowedTabs: ["Cars"])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: carsOnly), [SpaceMigration.spaceCars])
        XCTAssertEqual(UserAccessControl.allowedSubViews(policy: carsOnly), [SpaceMigration.subviewCars])
        XCTAssertTrue(UserAccessControl.isTabNameAllowed("Cars", policy: carsOnly))
        XCTAssertFalse(UserAccessControl.isTabNameAllowed("Energy", policy: carsOnly))

        let energyOnly = UserAccessPolicy(userId: "u_energy", allowedTabs: ["Energy"])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: energyOnly), [SpaceMigration.spaceEnergy])
        XCTAssertEqual(UserAccessControl.allowedSubViews(policy: energyOnly), [SpaceMigration.subviewEnergy])
        XCTAssertFalse(UserAccessControl.isTabNameAllowed("Cars", policy: energyOnly))

        let preUpgradeEnergyBoth = UserAccessPolicy(userId: "u_v2_en_both", allowedTabs: ["Energy"], schemaVersion: 2, allowedSubViews: ["energy", "cars"])
        XCTAssertEqual(UserAccessControl.allowedSubViews(policy: preUpgradeEnergyBoth), [SpaceMigration.subviewEnergy, SpaceMigration.subviewCars])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: preUpgradeEnergyBoth), [SpaceMigration.spaceEnergy, SpaceMigration.spaceCars])

        let preUpgradeEnergyCarsOnly = UserAccessPolicy(userId: "u_v2_en_cars", allowedTabs: ["Energy"], schemaVersion: 2, allowedSubViews: ["cars"])
        XCTAssertEqual(UserAccessControl.allowedSubViews(policy: preUpgradeEnergyCarsOnly), [SpaceMigration.subviewCars])
        XCTAssertEqual(UserAccessControl.allowedSpaces(policy: preUpgradeEnergyCarsOnly), [SpaceMigration.spaceCars])
    }

    func testHouseControlProtocolPayloadsAndDeltaMerge() throws {
        let batonPayload = HouseControlProtocol.ackBatonPayload(
            batonId: "meds",
            title: "Daily Meds",
            done: true,
            actor: "Sam"
        )
        XCTAssertEqual(batonPayload["baton_id"]?.stringValue, "meds")
        XCTAssertEqual(batonPayload["done"]?.boolValue, true)

        let claimPayload = HouseControlProtocol.claimAppliancePayload(
            entityId: "sensor.washer_power",
            applianceName: "Washer",
            actor: "Alex"
        )
        XCTAssertEqual(claimPayload["entity_id"]?.stringValue, "sensor.washer_power")
        XCTAssertEqual(claimPayload["appliance_name"]?.stringValue, "Washer")

        let snapshotJson: JSONObject = [
            "version": .int(2),
            "state": .object([
                "version": .int(2),
                "updated_at_ms": .int(1000),
                "batons": .object([
                    "meds": .object([
                        "id": .string("meds"),
                        "title": .string("Daily Meds"),
                        "done_at_ms": .int(900),
                        "done_by": .string("Sam"),
                    ]),
                ]),
                "appliance_claims": .object([:]),
                "promises": .array([.object(["id": .string("p1")])]),
                "thermostats": .array([.object(["id": .string("vt1")])]),
            ]),
        ]
        let snap = HouseControlProtocol.parseStateSnapshot(snapshotJson)
        XCTAssertEqual(snap.version, 2)
        XCTAssertEqual(snap.batons["meds"]?.doneBy, "Sam")
        XCTAssertEqual(snap.promiseCount, 1)
        XCTAssertEqual(snap.thermostatCount, 1)

        let delta = HouseControlProtocol.parseDeltaEvent([
            "version": .int(3),
            "updated_at_ms": .int(2000),
            "changed": .array([.string("appliance_claims"), .string("extra_ignored")]),
            "appliance_claims": .object([
                "sensor.washer_power": .object([
                    "entity_id": .string("sensor.washer_power"),
                    "appliance_name": .string("Washer"),
                    "claimed_by": .string("Alex"),
                    "claimed_at_ms": .int(2000),
                ]),
            ]),
        ])
        XCTAssertEqual(delta.changed, ["appliance_claims"])
        let merged = HouseControlProtocol.applyDelta(current: snap, delta: delta)
        XCTAssertEqual(merged.version, 3)
        XCTAssertEqual(merged.applianceClaims["sensor.washer_power"]?.claimedBy, "Alex")
        XCTAssertEqual(merged.batons["meds"]?.doneBy, "Sam")

        // Unrelated global updated_at_ms bump must NOT clear newer optimistic baton/claim when section timestamps are older
        let snapWithSectionTs = HouseControlProtocol.parseStateSnapshot([
            "version": .int(5),
            "updated_at_ms": .int(90_000),
            "batons_updated_at_ms": .int(1_000),
            "claims_updated_at_ms": .int(1_000),
            "batons": .object([
                "meds": .object([
                    "id": .string("meds"),
                    "title": .string("Meds"),
                    "done_at_ms": .int(0),
                    "done_by": .string(""),
                ]),
            ]),
            "appliance_claims": .object([
                "sensor.washer": .object([
                    "entity_id": .string("sensor.washer"),
                    "appliance_name": .string("Washer"),
                    "claimed_by": .string(""),
                    "claimed_at_ms": .int(0),
                ]),
            ]),
        ])
        let mergedBaton = HouseControlProtocol.mergeBatonState(
            batonId: "meds",
            localDoneAtMs: 5_000,
            localDoneBy: "Sam",
            snapshot: snapWithSectionTs
        )
        XCTAssertEqual(mergedBaton.0, 5_000)
        XCTAssertEqual(mergedBaton.1, "Sam")
        let mergedClaim = HouseControlProtocol.mergeApplianceClaimState(
            entityId: "sensor.washer",
            localClaimedBy: "Alex",
            localClaimedAtMs: 5_000,
            snapshot: snapWithSectionTs
        )
        XCTAssertEqual(mergedClaim.0, "Alex")
        XCTAssertEqual(mergedClaim.1, 5_000)
    }

    func testAccessibleEntitiesAndAreasFailClosedWhenPolicyNotReadyAndUserNil() async {
        let http = MockHTTPTransport { _ in HAHTTPResponse(statusCode: 200, data: Data("{}".utf8)) }
        let conn = MockWebSocketConnection()
        let secrets = InMemorySecretStore()
        let configStore = AppConfigStore(store: InMemoryKeyValueStore())
        let auth = HaAuth(http: http, secrets: secrets, configStore: configStore)
        let endpoints = Endpoints(configStore: configStore, http: http)
        let socket = HaSocket(
            http: http,
            wsTransport: MockWebSocketTransport(connection: conn),
            auth: auth,
            endpoints: endpoints
        )
        let ents = await socket.accessibleEntities()
        let areas = await socket.accessibleAreas()
        XCTAssertTrue(ents.isEmpty)
        XCTAssertTrue(areas.isEmpty)
    }
}
