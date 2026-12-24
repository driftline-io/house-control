import Foundation
import XCTest
@testable import HouseCore

final class Phase4EnginesTests: XCTestCase {
    func testHomeHealthScannerDetectsLowBatteryOfflineAndUpdates() {
        let entities: [String: Entity] = [
            "sensor.front_lock_battery": Entity(id: "sensor.front_lock_battery", state: "9", attrs: ["device_class": "battery", "friendly_name": "Front Lock Battery"]),
            "sensor.healthy_battery": Entity(id: "sensor.healthy_battery", state: "85", attrs: ["device_class": "battery"]),
            "light.garage": Entity(id: "light.garage", state: "unavailable", attrs: ["friendly_name": "Garage Light"]),
            "update.ha_core": Entity(id: "update.ha_core", state: "on", attrs: ["friendly_name": "HA Core", "latest_version": "2026.12"]),
        ]
        let report = HomeHealthScanner.scan(config: AppConfig(), entities: entities)
        XCTAssertEqual(report.lowBatteries.count, 1)
        XCTAssertEqual(report.lowBatteries[0].severity, 3)
        XCTAssertEqual(report.offlineDevices.count, 1)
        XCTAssertEqual(report.pendingUpdates.count, 1)
        XCTAssertEqual(report.totalIssues, 3)
        XCTAssertLessThan(report.score, 100)
    }

    func testDayPlannerBuildsPreCoolSunsetAndBedtimeSteps() {
        var cfg = AppConfig()
        cfg.entities.preCoolHotTempC = 30.0
        cfg.entities.forecastToday = "sensor.solar_today"
        let entities: [String: Entity] = [
            "sensor.solar_today": Entity(id: "sensor.solar_today", state: "24.0"),
            "climate.living_ac": Entity(id: "climate.living_ac", state: "off", attrs: ["friendly_name": "Living AC"]),
            "light.front_porch": Entity(id: "light.front_porch", state: "off", attrs: ["friendly_name": "Front Porch"]),
            "lock.front_door": Entity(id: "lock.front_door", state: "locked", attrs: ["friendly_name": "Front Door"]),
        ]
        let plan = DayPlanner.build(entities: entities, config: cfg, todayMaxTemp: 34.0)
        XCTAssertNotNil(plan)
        XCTAssertTrue(plan?.steps.contains(where: { $0.id == "precool" }) == true)
        XCTAssertTrue(plan?.steps.contains(where: { $0.id == "sunset_entry" }) == true)
        XCTAssertTrue(plan?.steps.contains(where: { $0.id == "bedtime_sweep" }) == true)
    }

    func testNaturalFlowParserExtractsTimeActionAndEntity() {
        let entities: [String: Entity] = [
            "light.living_lamp": Entity(id: "light.living_lamp", state: "on", attrs: ["friendly_name": "Living Lamp"]),
            "cover.west_blinds": Entity(id: "cover.west_blinds", state: "open", attrs: ["friendly_name": "West Blinds"]),
        ]
        let f1 = NaturalFlowParser.parse(prompt: "Turn off living lamp at 10:30pm", entities: entities)
        XCTAssertEqual(f1?.actionKind, "turn_off")
        XCTAssertEqual(f1?.actionEntityId, "light.living_lamp")
        XCTAssertEqual(f1?.triggerKind, "time")
        XCTAssertEqual(f1?.triggerValue, "22:30")

        let f2 = NaturalFlowParser.parse(prompt: "Close west blinds when over 32°", entities: entities)
        XCTAssertEqual(f2?.actionKind, "close_cover")
        XCTAssertEqual(f2?.actionEntityId, "cover.west_blinds")
        XCTAssertEqual(f2?.triggerKind, "temp_above")
        XCTAssertEqual(f2?.triggerValue, "32")
    }

    func testAlarmEvaluatorNextTriggerSunriseAndRinging() {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        let now = cal.date(from: DateComponents(year: 2026, month: 12, day: 14, hour: 6, minute: 50, second: 0))! // Monday
        let alarm = LocalAlarm(id: "a1", label: "Wake", hour: 7, minute: 0, weekdays: [1, 2, 3, 4, 5], enabled: true, sunriseMinutes: 20)

        let next = AlarmEvaluator.nextTriggerDate(alarm: alarm, now: now, calendar: cal)
        XCTAssertNotNil(next)
        XCTAssertEqual(cal.component(.hour, from: next!), 7)

        let progress = AlarmEvaluator.sunriseProgress(alarms: [alarm], now: now, calendar: cal)
        XCTAssertEqual(progress, 0.5, accuracy: 0.05)

        let atSeven = cal.date(from: DateComponents(year: 2026, month: 12, day: 14, hour: 7, minute: 0, second: 0))!
        XCTAssertEqual(AlarmEvaluator.activeRingingAlarm(alarms: [alarm], now: atSeven, calendar: cal)?.id, "a1")

        var alreadyFired = alarm
        alreadyFired.lastFiredKey = AlarmEvaluator.fireKey(for: atSeven, calendar: cal)
        XCTAssertNil(AlarmEvaluator.activeRingingAlarm(alarms: [alreadyFired], now: atSeven, calendar: cal))
    }

    func testTimerMathAndHabitTrackerSuggestions() {
        let t = SharedTimer(id: "t1", label: "Pasta", durationSec: 600, endEpochMs: 1_065_000)
        XCTAssertEqual(TimerMath.remainingSeconds(for: t, nowMs: 1_000_000), 65)
        XCTAssertEqual(TimerMath.formatCountdown(seconds: 65), "01:05")
        XCTAssertFalse(TimerMath.isFinished(t, nowMs: 1_000_000))
        XCTAssertTrue(TimerMath.isFinished(t, nowMs: 1_065_000))

        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        let dt = cal.date(from: DateComponents(year: 2026, month: 12, day: 14, hour: 19, minute: 15))!
        let tracker = HabitTracker(store: InMemoryKeyValueStore())
        let ev = ServiceCallEvent(domain: "light", service: "turn_on", entityIds: ["light.kitchen"], data: [:], ts: 0)
        tracker.record(event: ev, date: dt, calendar: cal)
        tracker.record(event: ev, date: dt, calendar: cal)
        let sug = tracker.suggestions(for: dt, calendar: cal)
        XCTAssertEqual(sug.first?.entityId, "light.kitchen")
        XCTAssertEqual(sug.first?.service, "turn_on")
    }

    func testBrainLogSyncParsesAndroidLovelaceDocAndStatus() throws {
        let nowMs: Int64 = 1_765_800_000_000
        let rawDocJSON = """
        {
          "title": "House Console Brain Log",
          "views": [],
          "house_console_brain_log": {
            "version": 1,
            "updatedAt": \(nowMs),
            "entries": [
              {
                "ts": \(nowMs - 120_000),
                "kind": "auto",
                "title": "Turn off Living AC · Door open",
                "savedDollars": 0.0,
                "id": "ac_open:living|ac_open_off",
                "reason": "Living AC ran 12m with Patio Door open. Trusted rule: Turn off AC fighting an open door/window (Auto + tell me).",
                "actions": ["Turn off Living AC"],
                "entityIds": ["climate.living_ac"],
                "areaName": "Living Room",
                "device": "Pixel Tablet (Wall)",
                "autonomous": true,
                "undo": [
                  {
                    "domain": "climate",
                    "service": "set_hvac_mode",
                    "entityId": "climate.living_ac",
                    "dataJson": "{\\"hvac_mode\\":\\"cool\\"}"
                  }
                ]
              },
              {
                "ts": \(nowMs - 600_000),
                "kind": "anomaly",
                "title": "Garage open late"
              }
            ]
          }
        }
        """
        let docVal = try JSONDecoder().decode(JSONValue.self, from: Data(rawDocJSON.utf8))
        let doc = try XCTUnwrap(docVal.objectValue)
        let entries = BrainLogSync.parseFromLovelaceDoc(doc)
        XCTAssertEqual(entries.count, 2)

        let first = entries[0]
        XCTAssertEqual(first.kind, "auto")
        XCTAssertEqual(BrainLogSync.kindLabel(first.kind), "Auto")
        XCTAssertTrue(BrainLogSync.isBrainAction(first))
        XCTAssertTrue(first.reason.contains("Patio Door open"))
        XCTAssertEqual(first.actions, ["Turn off Living AC"])
        XCTAssertEqual(first.areaName, "Living Room")
        XCTAssertEqual(first.device, "Pixel Tablet (Wall)")
        let undoSpec = try XCTUnwrap(first.undo.first?.toServiceCallSpec())
        XCTAssertEqual(undoSpec.domain, "climate")
        XCTAssertEqual(undoSpec.service, "set_hvac_mode")
        XCTAssertEqual(undoSpec.entityId, "climate.living_ac")
        XCTAssertEqual(undoSpec.data.str("hvac_mode"), "cool")

        let second = entries[1]
        XCTAssertFalse(BrainLogSync.isBrainAction(second))
        XCTAssertEqual(second.reason, "")

        let activeEnt = Entity(
            id: BrainLogSync.brainEntityId,
            state: "\(nowMs - 30_000)",
            attrs: ["device": .string("Wall Tablet")]
        )
        XCTAssertEqual(
            BrainLogSync.brainStatusSummary(entities: [activeEnt.id: activeEnt], nowMs: nowMs),
            "House Brain active on Wall Tablet"
        )
    }

    func testFamilyMessagingInteropWithAndroidDocAndNotifyResolution() throws {
        let rawDocJSON = """
        {
          "title": "House Console Family Chat",
          "views": [],
          "house_console_family_chat": {
            "version": 1,
            "updatedAt": 1765800000000,
            "messages": [
              {
                "id": "dev_1",
                "ts": 1765800001000,
                "senderPersonId": "person.jordan",
                "senderName": "Jordan",
                "senderDeviceId": "android_1",
                "recipientPersonId": "person.alex",
                "recipientName": "Alex",
                "text": "Dinner's ready!",
                "pushSent": true,
                "deliveryNote": "In-app + phone push sent"
              },
              {
                "id": "dev_2",
                "ts": 1765800002000,
                "senderPersonId": "person.alex",
                "senderName": "Alex",
                "senderDeviceId": "ios_1",
                "recipientPersonId": "family",
                "recipientName": "Family Chat",
                "text": "On my way!"
              }
            ]
          }
        }
        """
        let docVal = try JSONDecoder().decode(JSONValue.self, from: Data(rawDocJSON.utf8))
        let doc = try XCTUnwrap(docVal.objectValue)
        let parsed = FamilyMessaging.parseFromLovelaceDoc(doc)
        XCTAssertEqual(parsed.count, 2)
        XCTAssertEqual(parsed[0].threadKey, FamilyMessaging.threadKey("person.alex", "person.jordan"))
        XCTAssertEqual(parsed[1].threadKey, FamilyMessaging.familyGroupId)
        XCTAssertTrue(FamilyMessaging.isAddressedToDevice(parsed[0], selfId: "person.alex", thisDeviceId: "ios_1", isTabletMode: false))
        XCTAssertFalse(FamilyMessaging.isAddressedToDevice(parsed[1], selfId: "person.alex", thisDeviceId: "ios_1", isTabletMode: false))

        let roundTripped = FamilyMessaging.parseFromLovelaceDoc(FamilyMessaging.buildLovelaceDoc(messages: parsed))
        XCTAssertEqual(roundTripped.map(\.id), ["dev_1", "dev_2"])

        let ents: [String: Entity] = [
            "person.jordan": Entity(id: "person.jordan", state: "home", attrs: [
                "friendly_name": .string("Jordan"),
                "source": .string("device_tracker.pixel_10"),
                "device_trackers": .array([.string("device_tracker.pixel_10")]),
            ]),
            "person.alex": Entity(id: "person.alex", state: "not_home", attrs: [
                "friendly_name": .string("Alex"),
                "source": .string("device_tracker.alex_iphone"),
                "device_trackers": .array([.string("device_tracker.alex_iphone")]),
            ]),
        ]
        let svcs = FamilyMessaging.resolveNotifyServices(
            recipientPersonId: "person.alex",
            senderPersonId: "person.jordan",
            entities: ents,
            availableNotifyServices: ["mobile_app_pixel_10", "mobile_app_alex_iphone"]
        )
        XCTAssertEqual(svcs, ["mobile_app_alex_iphone"])
    }

    func testEnergyConduitKinematicsAndAnimatorScaleDotsAndSpeedWithKw() {
        let trickle = EnergyConduitKinematics.forPowerKw(0.12)
        let mild = EnergyConduitKinematics.forPowerKw(1.5)
        let strong = EnergyConduitKinematics.forPowerKw(4.5)
        let peak = EnergyConduitKinematics.forPowerKw(10.0)

        XCTAssertEqual(trickle.dotCount, 1)
        XCTAssertGreaterThan(mild.dotCount, trickle.dotCount)
        XCTAssertGreaterThan(strong.dotCount, mild.dotCount)
        XCTAssertEqual(peak.dotCount, 8)

        XCTAssertLessThan(trickle.speed, mild.speed)
        XCTAssertLessThan(mild.speed, strong.speed)
        XCTAssertLessThan(strong.speed, peak.speed)
        XCTAssertGreaterThan(peak.speed / trickle.speed, 4.0)

        var anim = EnergyConduitAnimator()
        let flows = AmbientEnergyFlows(
            solarToHome: 0.12,
            solarToBattery: 2.0,
            solarToGrid: 9.5
        )
        for _ in 0..<160 {
            anim.step(dtSec: 0.05, flows: flows)
        }

        let trickleCh = anim.channel(.solarHome)
        let midCh = anim.channel(.solarBattery)
        let surgeCh = anim.channel(.solarGrid)

        XCTAssertEqual(trickleCh.particles.count, 1)
        XCTAssertTrue((3...4).contains(midCh.particles.count))
        XCTAssertTrue((7...8).contains(surgeCh.particles.count))
        XCTAssertLessThan(trickleCh.particles[0].speed, midCh.particles[0].speed)
        XCTAssertLessThan(midCh.particles[0].speed, surgeCh.particles[0].speed)
    }
}
