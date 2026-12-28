import XCTest
@testable import HouseCore

final class NorthAmericaAndParityTests: XCTestCase {

    // MARK: - 1. North America Units, Clock, Terminology & Tariff Presets

    func testHaUnitSystemAndResolvedUnitPrefsUSAndCanada() {
        let usObj: JSONObject = [
            "country": .string("US"),
            "unit_system": .object([
                "temperature": .string("°F"),
                "length": .string("mi"),
                "wind_speed": .string("mph"),
                "pressure": .string("inHg"),
                "accumulated_precipitation": .string("in"),
            ]),
        ]
        let us = HaUnitSystem.fromGetConfig(usObj)
        XCTAssertTrue(us.isFahrenheit)
        XCTAssertTrue(us.isImperialDistance)
        XCTAssertTrue(us.isMphWind)

        let prefsUs = ResolvedUnitPrefs.resolve(config: AppConfig(), haUnitSystem: us, localeRegionCode: "US")
        XCTAssertTrue(prefsUs.isFahrenheit)
        XCTAssertTrue(prefsUs.isImperialDistance)
        XCTAssertTrue(prefsUs.use12HourClock)
        XCTAssertTrue(prefsUs.isUsEnglish)

        // Override to metric even in US HA instance
        var cfg = AppConfig()
        cfg.unitSystemPref = ResolvedUnitPrefs.prefMetric
        cfg.clockFormatPref = ResolvedUnitPrefs.clock24h
        cfg.englishVariant = ResolvedUnitPrefs.langEnGb
        let overrideMetric = ResolvedUnitPrefs.resolve(config: cfg, haUnitSystem: us, localeRegionCode: "US")
        XCTAssertFalse(overrideMetric.isFahrenheit)
        XCTAssertFalse(overrideMetric.isImperialDistance)
        XCTAssertFalse(overrideMetric.use12HourClock)
        XCTAssertFalse(overrideMetric.isUsEnglish)

        // Canada: °C + km + 12h + en-US terminology
        let ca = HaUnitSystem.fromGetConfig([
            "country": .string("CA"),
            "unit_system": .object(["temperature": .string("°C"), "length": .string("km"), "wind_speed": .string("km/h")]),
        ])
        let prefsCa = ResolvedUnitPrefs.resolve(config: AppConfig(), haUnitSystem: ca, localeRegionCode: "CA")
        XCTAssertFalse(prefsCa.isFahrenheit)
        XCTAssertFalse(prefsCa.isImperialDistance)
        XCTAssertTrue(prefsCa.use12HourClock)
        XCTAssertTrue(prefsCa.isUsEnglish)

        // Metric HA with blank country on an en_US device stays metric (°C & km)
        let metricBlankCountry = HaUnitSystem.fromGetConfig([
            "unit_system": .object(["temperature": .string("°C"), "length": .string("km")]),
        ])
        let resolvedBlank = ResolvedUnitPrefs.resolve(config: AppConfig(), haUnitSystem: metricBlankCountry, localeRegionCode: "US")
        XCTAssertFalse(resolvedBlank.isFahrenheit)
        XCTAssertFalse(resolvedBlank.isImperialDistance)
    }

    func testHouseUnitsConversionsAndFormatting() {
        XCTAssertEqual(HouseUnits.cToF(20.0), 68.0, accuracy: 0.01)
        XCTAssertEqual(HouseUnits.fToC(68.0), 20.0, accuracy: 0.01)
        XCTAssertEqual(HouseUnits.cDeltaToDisplay(10.0, isFahrenheit: true), 18.0, accuracy: 0.01)
        XCTAssertEqual(HouseUnits.formatSpeedKmh(100.0, imperial: true), "62 mph")
        XCTAssertEqual(HouseUnits.formatDistanceKm(100.0, imperial: true), "62 mi")
        XCTAssertEqual(HouseUnits.formatPressure(1013.25, unit: "hPa", imperial: true), "29.92 inHg")
        XCTAssertEqual(HouseUnits.formatPressure(29.92, unit: "inHg", imperial: false), "1013 hPa")
        XCTAssertEqual(HouseUnits.formatRainMm(25.4, imperial: true), "1.00 in")
        XCTAssertEqual(HouseUnits.formatClockString("16:30", use12Hour: true), "4:30 PM")
        XCTAssertEqual(HouseUnits.formatClockString("00:05", use12Hour: true), "12:05 AM")
        XCTAssertEqual(HouseUnits.formatClockString("16:30", use12Hour: false), "16:30")
    }

    func testClimateIntelligenceInUSFahrenheitAndMoldSpelling() {
        let thermostat = Entity(
            id: "climate.living_us",
            state: "off",
            attrs: [
                "friendly_name": .string("Living Thermostat"),
                "hvac_modes": .array([.string("off"), .string("cool"), .string("heat"), .string("dry")]),
                "temperature_unit": .string("°F"),
                "min_temp": .double(50.0),
                "max_temp": .double(90.0),
                "temperature": .double(74.0),
                "current_temperature": .double(78.0),
            ],
            lastChanged: 1_700_000_000
        )

        let bounds = HouseUnits.climateMinMaxStep(thermostat, haDefaultIsF: true)
        XCTAssertEqual(bounds.min, 50.0, accuracy: 0.01)
        XCTAssertEqual(bounds.max, 90.0, accuracy: 0.01)
        XCTAssertEqual(bounds.step, 1.0, accuracy: 0.01)

        let boost = ClimateIntelligence.buildOverridePlan(
            entity: thermostat,
            outsideTempC: 32.0,
            kind: ClimateIntelligence.kindBoost,
            durationMinutes: 60,
            nowMs: 1_700_000_000_000,
            haIsFahrenheit: true,
            unitPrefs: .usImperial
        )
        XCTAssertNotNil(boost)
        XCTAssertEqual(boost?.override.targetMode, "cool")
        XCTAssertTrue((65.0...73.0).contains(boost?.override.targetTemp ?? 0), "Expected °F cool setpoint in 65..73, got \(boost?.override.targetTemp ?? -1)")

        let bath = Area(id: "bath", name: "Bathroom", floor: "Main")
        let entities: [String: Entity] = [
            "sensor.bath_hum": Entity(
                id: "sensor.bath_hum",
                state: "82",
                attrs: ["device_class": .string("humidity"), "unit_of_measurement": .string("%")]
            ),
            "sensor.bath_temp": Entity(
                id: "sensor.bath_temp",
                state: "71.6",
                attrs: ["device_class": .string("temperature"), "unit_of_measurement": .string("°F")]
            ),
        ]
        let risks = ClimateIntelligence.assessRoomMouldRisks(
            config: AppConfig(),
            entities: entities,
            areas: [bath],
            areaOf: ["sensor.bath_hum": "bath", "sensor.bath_temp": "bath"],
            haIsFahrenheit: true,
            unitPrefs: .usImperial
        )
        XCTAssertEqual(risks.count, 1)
        XCTAssertEqual(risks[0].tempC, 22.0, accuracy: 0.2)
        XCTAssertTrue(risks[0].reason.localizedCaseInsensitiveContains("mold"))
        XCTAssertEqual(HouseStrings.moldWord(prefs: .usImperial, capitalized: true), "Mold")
        XCTAssertEqual(HouseStrings.moldWord(prefs: .metric, capitalized: true), "Mould")
    }

    func testTariffPresetsContainNorthAmerica() {
        let ids = Set(TariffPresets.all.map(\.id))
        XCTAssertTrue(ids.contains("us_flat"))
        XCTAssertTrue(ids.contains("us_tou"))
        XCTAssertTrue(ids.contains("ca_nem3"))
        XCTAssertTrue(ids.contains("canada_tou"))
    }

    // MARK: - 2. Vehicles, Family Locator & Network Parity Engines

    func testVehicleDiscoveryParsesPrefixAndMetricImperialUnits() {
        let entities: [String: Entity] = [
            "sensor.model_3_battery_level": Entity(id: "sensor.model_3_battery_level", state: "81", attrs: ["unit_of_measurement": .string("%")]),
            "sensor.model_3_battery_range": Entity(id: "sensor.model_3_battery_range", state: "240", attrs: ["unit_of_measurement": .string("mi")]),
            "binary_sensor.model_3_charging": Entity(id: "binary_sensor.model_3_charging", state: "off"),
            "sensor.model_3_inside_temperature": Entity(id: "sensor.model_3_inside_temperature", state: "68", attrs: ["unit_of_measurement": .string("°F")]),
            "lock.model_3_door_lock": Entity(id: "lock.model_3_door_lock", state: "locked"),
            "sensor.model_3_tire_pressure_front_left": Entity(id: "sensor.model_3_tire_pressure_front_left", state: "42.0", attrs: ["unit_of_measurement": .string("psi")]),
        ]
        let discovered = VehicleDiscovery.discover(config: AppConfig(), entities: entities, haDefaultIsF: true)
        XCTAssertEqual(discovered.count, 1)
        let ev = discovered[0]
        XCTAssertEqual(ev.batteryPct, 81)
        XCTAssertEqual(ev.rangeUnit, "mi")
        XCTAssertEqual(ev.insideTempC ?? 0, 20.0, accuracy: 0.2)
        XCTAssertEqual(ev.tireFL?.pressure ?? 0, 42.0, accuracy: 0.01)
    }

    func testFamilyLocatorPlacesMembersAndPausePrivacy() {
        var cfg = AppConfig()
        cfg.entities.familyLocator.pausedMembers["person.alex"] = Int64(Date().addingTimeInterval(3600).timeIntervalSince1970 * 1000)

        let entities: [String: Entity] = [
            "zone.home": Entity(
                id: "zone.home",
                state: "zoning",
                attrs: ["friendly_name": .string("Home"), "latitude": .double(37.7749), "longitude": .double(-122.4194), "radius": .double(100)]
            ),
            "person.alex": Entity(
                id: "person.alex",
                state: "not_home",
                attrs: ["friendly_name": .string("Alex"), "latitude": .double(37.80), "longitude": .double(-122.40)]
            ),
            "person.sam": Entity(
                id: "person.sam",
                state: "not_home",
                attrs: ["friendly_name": .string("Sam"), "latitude": .double(37.81), "longitude": .double(-122.41), "speed": .double(60), "speed_unit": .string("mph")]
            ),
        ]

        let places = FamilyLocatorEngine.collectPlaces(entities: entities, config: cfg.entities.familyLocator)
        XCTAssertEqual(places.count, 1)

        let members = FamilyLocatorEngine.buildFamilyMembers(config: cfg, entities: entities)
        XCTAssertEqual(members.count, 2)
        let sam = members.first(where: { $0.personId == "person.sam" })
        let alex = members.first(where: { $0.personId == "person.alex" })
        XCTAssertEqual(sam?.motionState, .driving)
        XCTAssertEqual(alex?.motionState, .paused)
        XCTAssertNil(alex?.lat, "Paused member coordinates must be scrubbed")
    }

    func testFamilyLocatorMergesHouseConsoleTrackerIntoPerson() {
        let nowSec: Double = 1_800_000_000
        let entities: [String: Entity] = [
            "person.jordan": Entity(
                id: "person.jordan",
                state: "home",
                attrs: [
                    "friendly_name": .string("Jordan"),
                    "source": .string("device_tracker.pixel_10_2"),
                    "device_trackers": .array([.string("device_tracker.pixel_10_2")]),
                    "latitude": .double(-33.868),
                    "longitude": .double(151.209),
                ],
                lastChanged: nowSec - 600
            ),
            "device_tracker.pixel_10_2": Entity(
                id: "device_tracker.pixel_10_2",
                state: "home",
                attrs: [
                    "friendly_name": .string("Pixel 10"),
                    "source_type": .string("gps"),
                    "latitude": .double(-33.868),
                    "longitude": .double(151.209),
                    "battery_level": .int(52),
                ],
                lastChanged: nowSec - 600
            ),
            "device_tracker.house_console_jordan_pixel_10": Entity(
                id: "device_tracker.house_console_jordan_pixel_10",
                state: "not_home",
                attrs: [
                    "friendly_name": .string("Jordan Pixel 10"),
                    "source_type": .string("gps"),
                    "latitude": .double(-33.872),
                    "longitude": .double(151.215),
                    "battery_level": .int(64),
                    "updated_epoch": .double(nowSec - 30),
                ],
                lastChanged: nowSec - 30
            ),
        ]
        let members = FamilyLocatorEngine.buildFamilyMembers(config: AppConfig(), entities: entities, nowSec: nowSec)
        XCTAssertEqual(members.count, 1)
        let jordan = members[0]
        XCTAssertEqual(jordan.personId, "person.jordan")
        XCTAssertEqual(jordan.trackerId, "device_tracker.pixel_10_2")
        XCTAssertEqual(jordan.lat ?? 0, -33.872, accuracy: 0.0001)
        XCTAssertEqual(jordan.lon ?? 0, 151.215, accuracy: 0.0001)
        XCTAssertEqual(jordan.batteryPct, 64)
    }

    func testNetworkDiscoveryDetectsTopologyTemperaturesInCelsiusAndSsidClients() {
        let entities: [String: Entity] = [
            "sensor.udm_pro_state": Entity(id: "sensor.udm_pro_state", state: "connected", attrs: ["friendly_name": .string("UDM Pro State")]),
            "sensor.udm_pro_cpu_utilization": Entity(id: "sensor.udm_pro_cpu_utilization", state: "34"),
            "sensor.udm_pro_memory_utilization": Entity(id: "sensor.udm_pro_memory_utilization", state: "58"),
            "sensor.udm_pro_cpu_temperature": Entity(id: "sensor.udm_pro_cpu_temperature", state: "122", attrs: ["unit_of_measurement": .string("°F"), "friendly_name": .string("UDM Pro CPU Temperature")]),
            "sensor.u6_lr_state": Entity(id: "sensor.u6_lr_state", state: "connected", attrs: ["friendly_name": .string("Living AP State")]),
            "device_tracker.iphone_jordan": Entity(id: "device_tracker.iphone_jordan", state: "home", attrs: ["friendly_name": .string("Jordan iPhone"), "source_type": .string("router"), "ip": .string("192.168.1.40"), "essid": .string("HomeWiFi"), "radio": .string("na")]),
        ]
        let net = NetworkDiscovery.discover(entities: entities)
        XCTAssertTrue(net.hasAnything)
        XCTAssertEqual(net.nodes.count, 2)
        let gw = net.nodes.first(where: { $0.kind == .gateway })
        XCTAssertNotNil(gw)
        XCTAssertEqual(gw?.temperatures.first?.celsius ?? 0, 50.0, accuracy: 0.2)
        XCTAssertEqual(net.onlineClients, 1)
    }

    // MARK: - 3. Crash Telemetry Redaction, Sentry Envelope & Opt-In Gate

    func testTelemetryRedactorSentryDsnEnvelopeAndOptInGate() async throws {
        XCTAssertFalse(AppConfig().crashTelemetryEnabled)

        let raw = "Bearer tok_secret_xyz eyJhbGciOi.payload.sig {\"password\":\"p@ss\"} https://ha.example.com:8123/api 10.0.0.8:8123 37.7749, -122.4194 alex@example.com"
        let clean = TelemetryRedactor.redact(raw)
        XCTAssertFalse(clean.contains("tok_secret_xyz"))
        XCTAssertFalse(clean.contains("eyJhbGciOi"))
        XCTAssertFalse(clean.contains("p@ss"))
        XCTAssertFalse(clean.contains("example.com"))
        XCTAssertFalse(clean.contains("10.0.0.8"))
        XCTAssertFalse(clean.contains("37.7749"))
        XCTAssertTrue(clean.contains("[URL_REDACTED]"))
        XCTAssertTrue(clean.contains("[COORDS_REDACTED]"))

        let dsn = ParsedSentryDsn.parse("https://pub123@o111.ingest.sentry.io/999")
        XCTAssertEqual(dsn?.envelopeURL.absoluteString, "https://o111.ingest.sentry.io/api/999/envelope/")
        XCTAssertNil(ParsedSentryDsn.parse("http://pub123@insecure.local/1"))

        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("hc-crash-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let vault = CrashVaultStore(directoryURL: tempDir)
        vault.startSessionMarkerAndCheckUncleanExit(platform: "ios", appVersion: "1.0", buildNumber: "1", osVersion: "iOS 18", deviceModel: "iPhone")
        // Second call while marker still present triggers unexpected_exit capture
        vault.startSessionMarkerAndCheckUncleanExit(platform: "ios", appVersion: "1.0", buildNumber: "1", osVersion: "iOS 18", deviceModel: "iPhone")
        let reports = vault.listReports()
        XCTAssertEqual(reports.count, 1)
        XCTAssertEqual(reports[0].kind, "unexpected_exit")

        let envData = SentryEnvelopeBuilder.buildEnvelope(for: reports[0])
        XCTAssertNotNil(envData)
        let lines = String(data: envData!, encoding: .utf8)!.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: "\n")
        XCTAssertEqual(lines.count, 3)

        var disabledCfg = AppConfig()
        disabledCfg.crashTelemetryEnabled = false
        disabledCfg.crashTelemetryEndpoint = "https://pub123@o111.ingest.sentry.io/999"
        let bundle = vault.buildRedactedSupportBundle(
            config: disabledCfg,
            unitPrefs: .usImperial,
            appVersion: "1.0",
            buildNumber: "1",
            osVersion: "iOS 18",
            deviceModel: "iPhone"
        )
        let bundleObj = try JSONSerialization.jsonObject(with: Data(bundle.utf8)) as? [String: Any]
        XCTAssertEqual(bundleObj?["resolvedFahrenheit"] as? Bool, true)
        XCTAssertFalse(bundle.contains("pub123"))
    }
}
