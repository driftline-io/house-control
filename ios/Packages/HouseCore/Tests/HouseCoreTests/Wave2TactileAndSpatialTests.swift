import XCTest
@testable import HouseCore

final class Wave2TactileAndSpatialTests: XCTestCase {

    func testAmbientOpticsApproachBloomAndDominoWaveParity() {
        let off = AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg: 5, sunAzimuthDeg: 270, avgRoomKelvin: 2700,
            isDark: true, enabled: false, isStill: false
        )
        XCTAssertEqual(off.alpha, 0, accuracy: 0.0001)

        let golden = AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg: 6, sunAzimuthDeg: 250, avgRoomKelvin: 2700,
            isDark: true, enabled: true, isStill: false
        )
        let nightStill = AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg: -18, sunAzimuthDeg: -45, avgRoomKelvin: nil,
            isDark: true, enabled: true, isStill: true
        )
        XCTAssertEqual(golden.alpha, 0.11, accuracy: 0.001)
        XCTAssertEqual(nightStill.alpha, 0.08, accuracy: 0.001)
        XCTAssertEqual(nightStill.lightAngleDeg, 315, accuracy: 0.01)
        XCTAssertNotEqual(golden.tintRgbHex, nightStill.tintRgbHex)

        XCTAssertEqual(
            ApproachBloomEngine.evaluateTier(hasMotion: true, hasFace: true, faceConfidence: 0.9, bleNearestRssiDbm: -50, lastApproachAgoMs: 0, ambientActive: false),
            .fullConsole
        )
        XCTAssertEqual(
            ApproachBloomEngine.evaluateTier(hasMotion: false, hasFace: true, faceConfidence: 0.6, bleNearestRssiDbm: nil, lastApproachAgoMs: 2_000, ambientActive: true),
            .nearBloom
        )
        XCTAssertEqual(
            ApproachBloomEngine.evaluateTier(hasMotion: true, hasFace: false, faceConfidence: 0, bleNearestRssiDbm: -80, lastApproachAgoMs: 25_000, ambientActive: true),
            .farGallery
        )
        let controls = ApproachBloomEngine.selectPersonalControls(
            personName: "Sam", areaName: "Kitchen", lightsOnInRoom: 2, tempC: 21.5, playingMediaTitle: "Jazz", frontDoorLocked: true
        )
        XCTAssertEqual(controls.count, 3)
        XCTAssertEqual(controls.map(\.id), ["lights", "media", "open_console"])

        let nodes = [
            DominoLightWavePlanner.RoomNode(areaId: "living", centerX: 0.1, centerY: 0.5, lightEntityIds: ["light.living"]),
            DominoLightWavePlanner.RoomNode(areaId: "kitchen", centerX: 0.5, centerY: 0.5, lightEntityIds: ["light.kitchen"]),
            DominoLightWavePlanner.RoomNode(areaId: "empty", centerX: 0.9, centerY: 0.5, lightEntityIds: []),
            DominoLightWavePlanner.RoomNode(areaId: "patio", centerX: 1.0, centerY: 0.5, lightEntityIds: ["light.patio"]),
        ]
        let wave = DominoLightWavePlanner.planDominoWave(originX: 0.1, originY: 0.5, rooms: nodes, floorSpanMeters: 10, msPerMeter: 140, maxDelayMs: 1_600, isStill: false)
        XCTAssertEqual(wave.map(\.areaId), ["living", "kitchen", "patio"])
        XCTAssertEqual(wave[0].delayMs, 0)
        XCTAssertEqual(wave[1].delayMs, 560)
        XCTAssertEqual(wave[2].delayMs, 1_260)

        let stillWave = DominoLightWavePlanner.planDominoWave(originX: 0.1, originY: 0.5, rooms: nodes, isStill: true)
        XCTAssertTrue(stillWave.allSatisfy { $0.delayMs == 0 })
    }

    func testRotaryBlindDeadboltPhysicsAndGeneratedContracts() {
        XCTAssertEqual(GeneratedSharedContracts.manifest.protocolVersion, HouseControlProtocol.protocolVersion)
        XCTAssertEqual(GeneratedSharedContracts.manifest.minClientProtocol, HouseControlProtocol.minClientProtocol)
        XCTAssertEqual(GeneratedSharedContracts.manifest.trackedSections, HouseControlProtocol.trackedSections)
        XCTAssertEqual(GeneratedSharedContracts.manifest.fadePresetsSeconds, [0, 1, 3, 10, 45])

        XCTAssertEqual(RotaryDialPhysics.angleDegToValue(dx: 0, dy: 0, min: 16, max: 30, step: 0.5), nil)
        XCTAssertNotNil(RotaryDialPhysics.angleDegToValue(dx: 0, dy: -80, min: 16, max: 30, step: 0.5))
        XCTAssertTrue(RotaryDialPhysics.crossedDetent(prevVal: 20.0, nextVal: 20.5, step: 0.5))
        XCTAssertEqual(RotaryDialPhysics.computeFlingTarget(currentVal: 20.0, angularVelocityDegPerSec: 500, min: 16, max: 30, step: 0.5), 21.0, accuracy: 0.001)
        XCTAssertEqual(RotaryDialPhysics.computeFlingTarget(currentVal: 20.0, angularVelocityDegPerSec: -900, min: 16, max: 30, step: 0.5), 18.5, accuracy: 0.001)
        XCTAssertLessThanOrEqual(abs(RotaryDialPhysics.rubberBandOvershootDeg(500)), 8.0)
        XCTAssertTrue((0.88...1.12).contains(RotaryDialPhysics.pitchScaleForStep(delta: 0.5, velocityDegPerSec: 900)))

        XCTAssertEqual(DirectBlindPullPhysics.verticalDragToPositionPct(startPct: 50, deltaYPx: -60, trackHeightPx: 120), 100)
        XCTAssertTrue((-28.0...28.0).contains(DirectBlindPullPhysics.slatTiltAngleDeg(dragVelocityYPxPerSec: 1800, openFrac: 0.1)))

        XCTAssertEqual(DeadboltThrowPhysics.throwProgress(dragPx: 82, trackWidthPx: 100, currentlyLocked: true), 0.82, accuracy: 0.001)
        XCTAssertEqual(DeadboltThrowPhysics.applyMagneticResistance(0.82), 0.82, accuracy: 0.001)
        XCTAssertTrue(DeadboltThrowPhysics.applyMagneticResistance(0.90) > 0.90)
        XCTAssertTrue(DeadboltThrowPhysics.crossedMidDetent(prevProgress: 0.45, nextProgress: 0.55))
        XCTAssertTrue(DeadboltThrowPhysics.didCompleteThrow(0.82))
    }

    func testTabAttentionEngineExcludesNoiseAndFlagsImportantItems() {
        let noisy = TabAttentionEngine.evaluate(
            config: AppConfig(),
            entities: [
                "light.living": Entity(id: "light.living", state: "on"),
                "cover.blind": Entity(id: "cover.blind", state: "open", attrs: ["device_class": .string("blind")]),
                "climate.ac": Entity(id: "climate.ac", state: "cool"),
                "weather.home": Entity(id: "weather.home", state: "sunny"),
            ]
        )
        XCTAssertTrue(noisy.byTabKey.isEmpty)
        XCTAssertTrue(noisy.badgeCountsByKey.isEmpty)

        let unreadMsg = FamilyMessage(
            id: "m_new",
            ts: 9_000,
            senderPersonId: "person.alex",
            senderName: "Alex",
            senderDeviceId: "dev_other",
            recipientPersonId: "person.sam",
            recipientName: "Sam",
            text: "Pick up milk please"
        )
        let latest = FamilyMessaging.latestUnreadMessage(
            in: [unreadMsg],
            selfId: "person.sam",
            lastReadByThread: [:],
            thisDeviceId: "dev_me",
            isTabletMode: false
        )
        XCTAssertEqual(latest?.id, "m_new")

        let alerts = TabAttentionEngine.evaluate(
            config: AppConfig(entities: EntityConfig(washerStatus: "sensor.washer")),
            entities: [
                "alarm_control_panel.home": Entity(id: "alarm_control_panel.home", state: "triggered"),
                "lock.front": Entity(id: "lock.front", state: "unlocked"),
                "weather.home": Entity(id: "weather.home", state: "lightning-rainy"),
                "sensor.washer": Entity(id: "sensor.washer", state: "finished"),
            ],
            unreadFamilyMessages: 2,
            latestUnreadMessage: latest,
            familySenderId: "person.sam",
            homeBatterySoc: 8.0,
            homeBatteryPowerKw: 0.0,
            dismissedIds: ["alarm:alarm_control_panel.home", "lock_open:lock.front"]
        )
        XCTAssertTrue(alerts.criticalTabKeys.contains("Security"))
        XCTAssertTrue(alerts.criticalTabKeys.contains("Energy"))
        XCTAssertEqual(alerts.badgeCountsByKey["Family"], 1)
        let famItem = alerts.byTabKey["Family", default: []].first
        XCTAssertEqual(famItem?.targetChatPeerId, "person.alex")
        XCTAssertEqual(famItem?.targetMessageId, "m_new")
        XCTAssertTrue(famItem?.detail.contains("Alex") == true)
        XCTAssertTrue(famItem?.detail.contains("Pick up milk please") == true)
        XCTAssertEqual(alerts.badgeCountsByKey["Weather"], 1)
        XCTAssertEqual(alerts.badgeCountsByKey["Devices"], 1)
        let secIds = alerts.byTabKey["Security", default: []].map(\.id)
        XCTAssertTrue(secIds.contains("alarm:alarm_control_panel.home"))
        XCTAssertFalse(secIds.contains("lock_open:lock.front"))

        // Household-synced dismissal hides finished washer across devices and reappears on a new cycle
        let brain = HouseControlProtocol.StateSnapshot(
            version: 3,
            attentionDismissals: [
                "appliance_done:washer": AttentionDismissalSync.Entry(
                    id: "appliance_done:washer",
                    dismissedAtMs: 1_005_000,
                    dismissedBy: "Alex",
                    entityChangedMs: 1_000_000
                )
            ]
        )
        let syncedHidden = TabAttentionEngine.evaluate(
            config: AppConfig(entities: EntityConfig(washerStatus: "sensor.washer")),
            entities: ["sensor.washer": Entity(id: "sensor.washer", state: "finished", lastChanged: 1_000.0)],
            haBrainState: brain,
            nowMs: 1_010_000
        )
        XCTAssertTrue(syncedHidden.byTabKey["Devices", default: []].isEmpty)
        let syncedNewCycle = TabAttentionEngine.evaluate(
            config: AppConfig(entities: EntityConfig(washerStatus: "sensor.washer")),
            entities: ["sensor.washer": Entity(id: "sensor.washer", state: "finished", lastChanged: 2_000.0)],
            haBrainState: brain,
            nowMs: 2_010_000
        )
        XCTAssertEqual(syncedNewCycle.byTabKey["Devices", default: []].first?.id, "appliance_done:washer")
    }

    func testAsleepVehicleStaleLockDoesNotAlertAndIgnoresChargeCableLock() {
        let ev = EvConfig(name: "MyCar", prefix: "mycar_", batteryLevel: "sensor.mycar_battery_level", location: "device_tracker.mycar_location", lock: "lock.mycar_lock")
        let cfg = AppConfig(entities: EntityConfig(evs: [ev]))
        let staleEntities: [String: Entity] = [
            "sensor.mycar_battery_level": Entity(id: "sensor.mycar_battery_level", state: "73"),
            "device_tracker.mycar_location": Entity(id: "device_tracker.mycar_location", state: "home"),
            "binary_sensor.mycar_status": Entity(id: "binary_sensor.mycar_status", state: "off", lastChanged: 2000.0),
            "lock.mycar_lock": Entity(id: "lock.mycar_lock", state: "unlocked", lastChanged: 1400.0),
        ]
        let staleCars = VehicleDiscovery.discover(config: cfg, entities: staleEntities)
        XCTAssertTrue(staleCars.first?.lockStateStale == true)
        let staleAlerts = TabAttentionEngine.evaluate(config: cfg, entities: staleEntities, vehicles: staleCars)
        XCTAssertFalse(staleAlerts.byTabKey["Cars", default: []].contains { $0.id.hasPrefix("car_unlock:") })

        let cableCfg = AppConfig(entities: EntityConfig(evs: [EvConfig(name: "MyCar", prefix: "mycar_", batteryLevel: "sensor.mycar_battery_level")]))
        let cableEntities: [String: Entity] = [
            "sensor.mycar_battery_level": Entity(id: "sensor.mycar_battery_level", state: "73"),
            "lock.mycar_charge_cable_lock": Entity(id: "lock.mycar_charge_cable_lock", state: "unlocked", lastChanged: 3000.0),
            "lock.mycar_lock": Entity(id: "lock.mycar_lock", state: "locked", lastChanged: 2500.0),
        ]
        let cableCars = VehicleDiscovery.discover(config: cableCfg, entities: cableEntities)
        XCTAssertEqual(cableCars.first?.lockEntity?.id, "lock.mycar_lock")
        XCTAssertFalse(TabAttentionEngine.evaluate(config: cableCfg, entities: cableEntities, vehicles: cableCars).byTabKey["Cars", default: []].contains { $0.id.hasPrefix("car_unlock:") })
    }
}
