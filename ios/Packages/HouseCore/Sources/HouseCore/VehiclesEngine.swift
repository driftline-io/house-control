import Foundation

// MARK: - Vehicle Auto-Discovery & State Model (Parity with Android `Vehicles.kt`)

public enum VehicleMotionState: String, Equatable, Sendable {
    case driving
    case charging
    case parkedHome
    case parkedAway
    case asleep
}

public struct TireReading: Equatable, Identifiable, Sendable {
    public var id: String { label }
    public let label: String
    public let pressure: Double?
    public let unit: String
    public let warning: Bool

    public init(label: String, pressure: Double?, unit: String, warning: Bool) {
        self.label = label
        self.pressure = pressure
        self.unit = unit
        self.warning = warning
    }
}

public struct VehicleSnapshot: Equatable, Identifiable, Sendable {
    public var id: String { "\(index):\(name)" }
    public let index: Int
    public let config: EvConfig
    public let name: String
    public let subtitle: String
    public let prefix: String
    public let motionState: VehicleMotionState
    public let atHome: Bool
    public let asleep: Bool

    // Battery & Charging
    public let batteryPct: Int?
    public let usableBatteryPct: Int?
    public let rangeRaw: Double?
    public let estRangeRaw: Double?
    public let rangeUnit: String
    public let chargingState: String?
    public let isCharging: BooleanFlag
    public let chargePowerKw: Double?
    public let chargeRate: Double?
    public let chargeRateUnit: String
    public let chargerCurrentA: Int?
    public let chargerVoltageV: Int?
    public let energyAddedKwh: Double?
    public let timeToFullIso: String?
    public let cablePlugged: Bool?

    public let chargeSwitch: Entity?
    public let chargeLimitNumber: Entity?
    public let chargeCurrentNumber: Entity?
    public let chargePortCover: Entity?
    public let chargeCableLock: Entity?

    // Security & Closures
    public let lockEntity: Entity?
    public let sentrySwitch: Entity?
    public let dashcamSensor: Entity?
    public let userPresent: Bool?
    public let frontDriverDoor: Entity?
    public let frontPassengerDoor: Entity?
    public let rearDriverDoor: Entity?
    public let rearPassengerDoor: Entity?
    public let windowsCover: Entity?
    public let frunkCover: Entity?
    public let trunkCover: Entity?

    // Climate & Comfort
    public let climateEntity: Entity?
    public let insideTempC: Double?
    public let outsideTempC: Double?
    public let defrostSwitch: Entity?
    public let preconditioning: Bool?
    public let seatHeaters: [Entity]
    public let steeringHeater: Entity?

    // Tires
    public let tireFL: TireReading?
    public let tireFR: TireReading?
    public let tireRL: TireReading?
    public let tireRR: TireReading?

    // Location & Trip
    public let locationTracker: Entity?
    public let speedKmh: Double?
    public let shiftState: String?
    public let odometerRaw: Double?
    public let odometerUnit: String
    public let destination: String?
    public let distanceToArrivalRaw: Double?
    public let timeToArrivalIso: String?
    public let socAtArrival: Int?
    public let updateEntity: Entity?
    public let wakeButton: Entity?
    public let flashButton: Entity?
    public let honkButton: Entity?
    public let homelinkButton: Entity?
    public let activeImageUrl: String?
    public let topDownImageUrl: String?
    public let entityCount: Int
    public let isManualOnly: Bool
    public let garageMeta: EvGarageMeta?
    public let lockStateStale: Bool

    public typealias BooleanFlag = Bool
}

public enum VehicleDiscovery {
    private static let nonDoorLockTokens = ["charge_cable", "cable", "charge_port", "child", "glovebox", "speed_limit", "valet"]

    public static func isSecondaryVehicleLockId(_ entityId: String) -> Bool {
        let slug = entityId.split(separator: ".").dropFirst().joined(separator: ".").lowercased()
        return nonDoorLockTokens.contains { slug.contains($0) }
    }
    public static func discover(
        config: AppConfig,
        entities: [String: Entity],
        haDefaultIsF: Bool = false
    ) -> [VehicleSnapshot] {
        let configured = config.entities.resolvedEvs()
        let configs = configured.isEmpty ? autoDiscoverConfigs(entities: entities) : configured
        return configs.enumerated().map { idx, ev in
            buildSnapshot(index: idx, ev: ev, entities: entities, haDefaultIsF: haDefaultIsF)
        }
    }

    public static func autoDiscoverConfigs(entities: [String: Entity]) -> [EvConfig] {
        var prefixes: [String] = []
        var seen: Set<String> = []
        for e in entities.values.sorted(by: { $0.id < $1.id }) {
            let slug = e.slug.lowercased()
            let candidate: String?
            if e.domain == "sensor", slug.hasSuffix("_battery_range") {
                candidate = String(slug.dropLast("battery_range".count))
            } else if e.domain == "sensor", slug.hasSuffix("_tire_pressure_front_left") {
                candidate = String(slug.dropLast("tire_pressure_front_left".count))
            } else if e.domain == "cover", slug.hasSuffix("_frunk") {
                candidate = String(slug.dropLast("frunk".count))
            } else {
                candidate = nil
            }
            if let p = candidate, !p.isEmpty, seen.insert(p).inserted {
                prefixes.append(p)
            }
        }
        return prefixes.map { pref in
            let pretty = pref
                .trimmingCharacters(in: CharacterSet(charactersIn: "_"))
                .split(separator: "_")
                .map { $0.prefix(1).uppercased() + $0.dropFirst() }
                .joined(separator: " ")
            return EvConfig(name: pretty.isEmpty ? "Vehicle" : pretty, prefix: pref)
        }
    }

    public static func inferPrefix(ev: EvConfig) -> String {
        let explicit = ev.prefix.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if !explicit.isEmpty {
            return explicit.hasSuffix("_") ? explicit : "\(explicit)_"
        }
        let hints: [(String, [String])] = [
            (ev.batteryLevel, ["_battery_level", "_battery", "_soc"]),
            (ev.range, ["_battery_range", "_range"]),
            (ev.location, ["_location", "_tracker"]),
            (ev.lock, ["_lock", "_door_lock"]),
            (ev.climate, ["_climate", "_hvac"]),
            (ev.charging, ["_charging"]),
        ]
        for (id, suffixes) in hints where !id.isEmpty {
            let slug = id.split(separator: ".").dropFirst().joined(separator: ".").lowercased()
            for suf in suffixes where slug.hasSuffix(suf) && slug.count > suf.count {
                return String(slug.dropLast(suf.count)) + "_"
            }
        }
        return ""
    }

    public static func activeImageUrlFor(
        ev: EvConfig,
        state: VehicleMotionState,
        fallbackEntityPicture: String? = nil
    ) -> String? {
        let primary = ev.imageUrl.trimmingCharacters(in: .whitespacesAndNewlines).nilIfBlank
        let driving = ev.drivingImageUrl.trimmingCharacters(in: .whitespacesAndNewlines).nilIfBlank
        let charging = ev.chargingImageUrl.trimmingCharacters(in: .whitespacesAndNewlines).nilIfBlank
        switch state {
        case .driving: return driving ?? primary ?? fallbackEntityPicture
        case .charging: return charging ?? primary ?? fallbackEntityPicture
        case .parkedHome, .parkedAway, .asleep: return primary ?? fallbackEntityPicture
        }
    }

    private static func buildSnapshot(
        index: Int,
        ev: EvConfig,
        entities: [String: Entity],
        haDefaultIsF: Bool
    ) -> VehicleSnapshot {
        let prefix = inferPrefix(ev: ev)
        let matched: [Entity]
        if !prefix.isEmpty {
            matched = entities.values.filter { e in
                let slug = e.slug.lowercased()
                return slug.hasPrefix(prefix) || slug.contains("_\(prefix)")
            }
        } else {
            let ids = [ev.batteryLevel, ev.range, ev.charging, ev.power, ev.cable, ev.location, ev.lock, ev.insideTemp, ev.climate]
            matched = ids.filter { !$0.isEmpty }.compactMap { entities[$0] }
        }

        func byId(_ id: String) -> Entity? {
            id.isEmpty ? nil : entities[id]
        }
        func find(_ domain: String, _ suffixes: String...) -> Entity? {
            for suf in suffixes {
                if let hit = matched.first(where: { $0.domain == domain && $0.slug.lowercased().hasSuffix(suf) }) {
                    return hit
                }
            }
            return nil
        }
        func num(_ e: Entity?) -> Double? {
            guard let e, e.available else { return nil }
            return Double(e.state)
        }

        let battEnt = byId(ev.batteryLevel) ?? find("sensor", "_battery_level", "_state_of_charge", "_soc")
        let usableBattEnt = find("sensor", "_usable_battery_level")
        let rangeEnt = byId(ev.range) ?? find("sensor", "_battery_range", "_range")
        let estRangeEnt = find("sensor", "_estimate_battery_range", "_ideal_battery_range")
        let chargingEnt = byId(ev.charging) ?? find("sensor", "_charging", "_charging_state") ?? find("binary_sensor", "_charging")
        let powerEnt = byId(ev.power) ?? find("sensor", "_charger_power", "_charging_power")
        let rateEnt = find("sensor", "_charge_rate")
        let currentEnt = find("sensor", "_charger_current")
        let voltageEnt = find("sensor", "_charger_voltage")
        let energyAddedEnt = find("sensor", "_charge_energy_added")
        let timeToFullEnt = find("sensor", "_time_to_full_charge")
        let cableEnt = byId(ev.cable) ?? find("binary_sensor", "_charge_cable", "_plugged_in", "_charger")
        let chargeSwitch = find("switch", "_charge", "_charging")
        let chargeLimitNum = find("number", "_charge_limit")
        let chargeCurrentNum = find("number", "_charge_current", "_charging_amps")
        let chargePortCover = find("cover", "_charge_port_door", "_charge_port")
        let chargeCableLock = find("lock", "_charge_cable_lock")

        let lockEnt: Entity? = {
            if !ev.lock.isEmpty && !isSecondaryVehicleLockId(ev.lock), let hit = entities[ev.lock] { return hit }
            if !prefix.isEmpty {
                let candidates = entities.values.filter { e in
                    let slug = e.slug.lowercased()
                    return e.domain == "lock" && !isSecondaryVehicleLockId(e.id) && (slug.hasPrefix(prefix) || slug.contains("_\(prefix)"))
                }
                for want in ["\(prefix)lock", "\(prefix)door_lock", "\(prefix)doors"] {
                    if let exact = candidates.first(where: { $0.slug.lowercased() == want }) { return exact }
                }
                if let suf = candidates.first(where: { $0.slug.lowercased().hasSuffix("_lock") || $0.slug.lowercased().hasSuffix("_door_lock") }) { return suf }
            }
            return (!ev.lock.isEmpty && !isSecondaryVehicleLockId(ev.lock)) ? entities[ev.lock] : nil
        }()
        let sentrySwitch = find("switch", "_sentry_mode", "_sentry")
        let dashcamSensor = find("binary_sensor", "_dashcam")
        let statusSensor = find("binary_sensor", "_status", "_online")
        let userPresentSensor = find("binary_sensor", "_user_present")

        let fdDoor = find("binary_sensor", "_front_driver_door", "_driver_front_door")
        let fpDoor = find("binary_sensor", "_front_passenger_door", "_passenger_front_door")
        let rdDoor = find("binary_sensor", "_rear_driver_door", "_driver_rear_door")
        let rpDoor = find("binary_sensor", "_rear_passenger_door", "_passenger_rear_door")
        let windowsCover = find("cover", "_windows")
        let frunkCover = find("cover", "_frunk", "_front_trunk")
        let trunkCover = find("cover", "_trunk", "_boot", "_tailgate")

        let climateEnt = byId(ev.climate) ?? find("climate", "_climate", "_hvac")
        let insideTempEnt = byId(ev.insideTemp) ?? find("sensor", "_inside_temperature", "_cabin_temperature")
        let outsideTempEnt = find("sensor", "_outside_temperature", "_exterior_temperature")
        let defrostSwitch = find("switch", "_defrost")
        let precondSensor = find("binary_sensor", "_preconditioning")

        let seatHeaters = matched.filter { $0.domain == "select" && $0.id.lowercased().contains("seat_heater") }
            .sorted { $0.id < $1.id }
        let steeringHeater = find("select", "_steering_wheel_heater") ?? find("switch", "_steering_wheel_heater")

        func tire(_ label: String, _ pos: String) -> TireReading? {
            let s = find("sensor", "_tire_pressure_\(pos)", "_tyre_pressure_\(pos)")
            let w = find("binary_sensor", "_tire_pressure_warning_\(pos)", "_tyre_pressure_warning_\(pos)")
            if s == nil && w == nil { return nil }
            return TireReading(
                label: label,
                pressure: num(s),
                unit: s?.str("unit_of_measurement")?.nilIfBlank ?? "psi",
                warning: w?.isOn == true
            )
        }

        let locTracker = byId(ev.location) ?? find("device_tracker", "_location", "_tracker")
        let speedEnt = find("sensor", "_speed")
        let shiftEnt = find("sensor", "_shift_state")
        let odoEnt = find("sensor", "_odometer", "_mileage")
        let destEnt = find("sensor", "_destination")
        let distArrEnt = find("sensor", "_distance_to_arrival")
        let timeArrEnt = find("sensor", "_time_to_arrival")
        let socArrEnt = find("sensor", "_state_of_charge_at_arrival")
        let updateEnt = find("update", "_update", "_software_update", "_firmware")

        let wakeBtn = find("button", "_wake", "_wake_up", "_force_data_update")
        let flashBtn = find("button", "_flash_lights", "_flash")
        let honkBtn = find("button", "_honk_horn", "_horn")
        let homelinkBtn = find("button", "_homelink")

        let battPct = num(battEnt).map { Int($0.rounded()) }
        let rangeRaw = num(rangeEnt)
        let chargingLow = (chargingEnt?.state ?? "").lowercased()
        let chargePowerKw: Double? = num(powerEnt).map { raw in
            powerEnt?.str("unit_of_measurement")?.lowercased() == "w" ? raw / 1000.0 : raw
        }
        let isCharging = chargingLow == "charging" || chargingLow == "on" || (chargePowerKw ?? 0.0) > 0.2
        let speedKmh = EntityResolver.evSpeedKmh(ev, entities: entities) ?? num(speedEnt).map { raw in
            HouseUnits.speedToKmh(raw, unit: speedEnt?.str("unit_of_measurement"), haDefaultIsMph: false)
        }
        let shiftStr = shiftEnt.flatMap { $0.available ? $0.state : nil }
        let isDriving = (speedKmh ?? 0.0) > EntityResolver.evDrivingSpeedKmh ||
            (shiftStr.map { ["D", "R", "DRIVE", "REVERSE"].contains($0.uppercased()) } ?? false)
        let atHome = EntityResolver.isEvAtHome(ev, entities: entities)
        let statusAsleep = statusSensor.map { $0.available && $0.state.caseInsensitiveCompare("off") == .orderedSame } ?? false
        let coreAllUnknown = battPct == nil && rangeRaw == nil && (lockEnt?.available != true) && num(insideTempEnt) == nil
        let asleep = !isDriving && !isCharging && (statusAsleep || (coreAllUnknown && !matched.isEmpty))
        let lockStale = asleep && !(lockEnt != nil && statusSensor != nil && lockEnt!.lastChanged > 0 && statusSensor!.lastChanged > 0 && lockEnt!.lastChanged > statusSensor!.lastChanged + 5.0)

        let motionState: VehicleMotionState = {
            if isDriving { return .driving }
            if isCharging { return .charging }
            if asleep { return .asleep }
            if atHome { return .parkedHome }
            return .parkedAway
        }()

        let insideC: Double? = {
            if let raw = num(insideTempEnt) {
                return HouseUnits.tempToC(raw, entityUnit: insideTempEnt?.str("unit_of_measurement"), haDefaultIsF: haDefaultIsF)
            }
            if let raw = climateEnt?.double("current_temperature") {
                return HouseUnits.tempToC(raw, entityUnit: climateEnt?.str("temperature_unit"), haDefaultIsF: haDefaultIsF)
            }
            return nil
        }()
        let outsideC: Double? = num(outsideTempEnt).map { raw in
            HouseUnits.tempToC(raw, entityUnit: outsideTempEnt?.str("unit_of_measurement"), haDefaultIsF: haDefaultIsF)
        }

        let fallbackPic = matched
            .filter { $0.domain != "update" && $0.domain != "media_player" }
            .compactMap { $0.str("entity_picture")?.nilIfBlank }
            .first
        let activeUrl = activeImageUrlFor(ev: ev, state: motionState, fallbackEntityPicture: fallbackPic)
        let displayName = ev.name.nilIfBlank ?? {
            let clean = prefix.trimmingCharacters(in: CharacterSet(charactersIn: "_"))
                .split(separator: "_")
                .map { $0.prefix(1).uppercased() + $0.dropFirst() }
                .joined(separator: " ")
            return clean.isEmpty ? "Vehicle \(index + 1)" : clean
        }()

        return VehicleSnapshot(
            index: index,
            config: ev,
            name: displayName,
            subtitle: ev.subtitle.trimmingCharacters(in: .whitespacesAndNewlines),
            prefix: prefix,
            motionState: motionState,
            atHome: atHome,
            asleep: asleep,
            batteryPct: battPct,
            usableBatteryPct: num(usableBattEnt).map { Int($0.rounded()) },
            rangeRaw: rangeRaw,
            estRangeRaw: num(estRangeEnt),
            rangeUnit: rangeEnt?.str("unit_of_measurement")?.nilIfBlank ?? "km",
            chargingState: chargingEnt.flatMap { $0.available ? $0.state : nil },
            isCharging: isCharging,
            chargePowerKw: chargePowerKw,
            chargeRate: num(rateEnt),
            chargeRateUnit: rateEnt?.str("unit_of_measurement")?.nilIfBlank ?? "km/h",
            chargerCurrentA: num(currentEnt).map { Int($0.rounded()) },
            chargerVoltageV: num(voltageEnt).map { Int($0.rounded()) },
            energyAddedKwh: num(energyAddedEnt),
            timeToFullIso: timeToFullEnt.flatMap { $0.available ? $0.state : nil },
            cablePlugged: cableEnt.flatMap { $0.available ? $0.isOn : nil },
            chargeSwitch: chargeSwitch,
            chargeLimitNumber: chargeLimitNum,
            chargeCurrentNumber: chargeCurrentNum,
            chargePortCover: chargePortCover,
            chargeCableLock: chargeCableLock,
            lockEntity: lockEnt,
            sentrySwitch: sentrySwitch,
            dashcamSensor: dashcamSensor,
            userPresent: userPresentSensor.flatMap { $0.available ? $0.isOn : nil },
            frontDriverDoor: fdDoor,
            frontPassengerDoor: fpDoor,
            rearDriverDoor: rdDoor,
            rearPassengerDoor: rpDoor,
            windowsCover: windowsCover,
            frunkCover: frunkCover,
            trunkCover: trunkCover,
            climateEntity: climateEnt,
            insideTempC: insideC,
            outsideTempC: outsideC,
            defrostSwitch: defrostSwitch,
            preconditioning: precondSensor.flatMap { $0.available ? $0.isOn : nil },
            seatHeaters: seatHeaters,
            steeringHeater: steeringHeater,
            tireFL: tire("FL", "front_left"),
            tireFR: tire("FR", "front_right"),
            tireRL: tire("RL", "rear_left"),
            tireRR: tire("RR", "rear_right"),
            locationTracker: locTracker,
            speedKmh: speedKmh,
            shiftState: shiftStr,
            odometerRaw: num(odoEnt) ?? ev.garage?.manualOdometerKm,
            odometerUnit: odoEnt?.str("unit_of_measurement")?.nilIfBlank ?? "km",
            destination: destEnt.flatMap { $0.available ? $0.state : nil },
            distanceToArrivalRaw: num(distArrEnt),
            timeToArrivalIso: timeArrEnt.flatMap { $0.available ? $0.state : nil },
            socAtArrival: num(socArrEnt).map { Int($0.rounded()) },
            updateEntity: updateEnt,
            wakeButton: wakeBtn,
            flashButton: flashBtn,
            honkButton: honkBtn,
            homelinkButton: homelinkBtn,
            activeImageUrl: activeUrl,
            topDownImageUrl: ev.topDownImageUrl.trimmingCharacters(in: .whitespacesAndNewlines).nilIfBlank,
            entityCount: matched.count,
            isManualOnly: ev.garage?.manualOnly == true,
            garageMeta: ev.garage,
            lockStateStale: lockStale
        )
    }
}
