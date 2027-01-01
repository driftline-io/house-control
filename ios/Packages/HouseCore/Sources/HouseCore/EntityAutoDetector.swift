import Foundation

/// Scans live Home Assistant entities and suggests mappings for blank `EntityConfig` fields
/// using standard HA domains, `device_class` attributes, and common naming conventions.
/// Never overwrites fields that are already configured.
public enum EntityAutoDetector {
    public struct DetectionResult: Equatable, Sendable {
        public var config: EntityConfig
        public var filledCount: Int

        public init(config: EntityConfig, filledCount: Int) {
            self.config = config
            self.filledCount = filledCount
        }
    }

    public static func detect(current: EntityConfig, entities: [String: Entity]) -> DetectionResult {
        let all = entities.values.filter { $0.state != "unavailable" }
        let sensors = all.filter { $0.domain == "sensor" }
        let binaries = all.filter { $0.domain == "binary_sensor" }
        let switches = all.filter { $0.domain == "switch" || $0.domain == "input_boolean" }

        func pick(
            _ candidates: [Entity],
            deviceClass: String? = nil,
            mustContainAll: [String] = [],
            anyOf: [String] = [],
            exclude: [String] = [],
            preferNumeric: Bool = false
        ) -> String {
            let filtered = candidates.filter { e in
                let text = "\(e.id) \(e.name)".lowercased()
                if let deviceClass, e.str("device_class") != deviceClass { return false }
                if mustContainAll.contains(where: { !text.contains($0) }) { return false }
                if !anyOf.isEmpty && !anyOf.contains(where: { text.contains($0) }) { return false }
                if exclude.contains(where: { text.contains($0) }) { return false }
                return true
            }
            guard !filtered.isEmpty else { return "" }
            let ranked = filtered.sorted { lhs, rhs in
                if preferNumeric {
                    let ln = Double(lhs.state) != nil ? 1 : 0
                    let rn = Double(rhs.state) != nil ? 1 : 0
                    if ln != rn { return ln > rn }
                }
                let lid = lhs.id.lowercased()
                let rid = rhs.id.lowercased()
                let la = anyOf.contains(where: { lid.contains($0) }) ? 1 : 0
                let ra = anyOf.contains(where: { rid.contains($0) }) ? 1 : 0
                if la != ra { return la > ra }
                if lhs.id.count != rhs.id.count { return lhs.id.count < rhs.id.count }
                return lhs.id < rhs.id
            }
            return ranked[0].id
        }

        func pickPower(_ anyOf: [String], exclude: [String] = []) -> String {
            let first = pick(sensors, deviceClass: "power", anyOf: anyOf, exclude: exclude, preferNumeric: true)
            if !first.isBlank { return first }
            let expanded = anyOf.map { "\($0)_power" } + anyOf.map { "\($0) power" }
            return pick(sensors, anyOf: expanded, exclude: exclude, preferNumeric: true)
        }

        func pickEnergy(_ anyOf: [String], exclude: [String] = []) -> String {
            pick(sensors, deviceClass: "energy", anyOf: anyOf, exclude: exclude, preferNumeric: true)
        }

        var count = 0
        func fill(_ existing: String, _ candidate: () -> String) -> String {
            if !existing.isBlank { return existing }
            let found = candidate()
            if !found.isBlank { count += 1 }
            return found
        }

        // Detect all EVs whose battery + range sensors share a common slug
        var detectedEvSlugs: [String] = []
        var seenSlugs = Set<String>()
        func addSlug(_ slug: String) {
            if !slug.isEmpty && seenSlugs.insert(slug).inserted {
                detectedEvSlugs.append(slug)
            }
        }

        let sortedSensors = sensors.sorted { $0.id < $1.id }
        for s in sortedSensors {
            let stripped = s.id.removingPrefix("sensor.")
            if stripped.hasSuffix("_battery_level") {
                let base = String(stripped.dropLast("_battery_level".count))
                if entities.keys.contains(where: { $0.hasPrefix("sensor.\(base)_") && $0.contains("range") }) {
                    addSlug(base)
                }
            }
        }

        let fallbackEvBattery = pick(
            sensors,
            deviceClass: "battery",
            anyOf: ["ev", "car", "vehicle", "tesla", "rivian", "polestar", "ioniq", "byd", "atto", "model_"],
            exclude: ["phone", "watch", "tablet", "ipad", "pixel", "iphone", "home_battery", "solar", "inverter"],
            preferNumeric: true
        )
        if !fallbackEvBattery.isBlank {
            let stripped = fallbackEvBattery.removingPrefix("sensor.")
            let slug = stripped.replacingRegex("_(battery_level|battery|soc|state_of_charge)$", with: "")
            addSlug(slug)
        }

        func buildEvFromSlug(_ slug: String, existing: EvConfig) -> EvConfig {
            func pickFor(_ domain: String, anyOf: [String], exclude: [String] = []) -> String {
                let pool = all.filter { $0.domain == domain && $0.id.lowercased().contains(slug) }
                return pick(pool, anyOf: anyOf, exclude: exclude)
            }
            return EvConfig(
                name: fill(existing.name) {
                    slug.replacingOccurrences(of: "_", with: " ").capitalizingFirstLetter()
                },
                prefix: fill(existing.prefix) { "\(slug)_" },
                batteryLevel: fill(existing.batteryLevel) { pickFor("sensor", anyOf: ["battery_level", "battery", "soc"]) },
                range: fill(existing.range) { pickFor("sensor", anyOf: ["range"]) },
                charging: fill(existing.charging) {
                    let bin = pickFor("binary_sensor", anyOf: ["charg"])
                    return bin.isBlank ? pickFor("sensor", anyOf: ["charging_state", "charger_state"]) : bin
                },
                power: fill(existing.power) { pickFor("sensor", anyOf: ["power", "charger_power"]) },
                cable: fill(existing.cable) { pickFor("binary_sensor", anyOf: ["plug", "cable", "charge_port"]) },
                location: fill(existing.location) { pickFor("device_tracker", anyOf: ["location", "tracker", slug]) },
                lock: fill(existing.lock) { pickFor("lock", anyOf: ["lock", "door", slug], exclude: ["charge_cable", "cable", "charge_port", "child", "glovebox", "speed_limit", "valet"]) },
                insideTemp: fill(existing.insideTemp) { pickFor("sensor", anyOf: ["inside_temp", "interior_temp", "cabin_temp", "temperature"]) },
                climate: fill(existing.climate) { pickFor("climate", anyOf: ["climate", "hvac", slug]) }
            )
        }

        var mergedEvs = current.resolvedEvs()
        for slug in detectedEvSlugs {
            if let matchIdx = mergedEvs.firstIndex(where: {
                let trimmedPrefix = $0.prefix.trimmingCharacters(in: .whitespacesAndNewlines).trimmingTrailing("_")
                return trimmedPrefix.caseInsensitiveCompare(slug) == .orderedSame ||
                    $0.batteryLevel.lowercased().contains(slug)
            }) {
                mergedEvs[matchIdx] = buildEvFromSlug(slug, existing: mergedEvs[matchIdx])
            } else {
                mergedEvs.append(buildEvFromSlug(slug, existing: EvConfig()))
            }
        }

        var updated = current
        // Energy / Solar / Battery
        updated.pvPower = fill(current.pvPower) {
            pickPower(["pv_power", "solar_power", "total_dc_power", "pv", "solar"], exclude: ["pv1", "pv2", "mppt", "forecast", "daily", "today", "tomorrow"])
        }
        updated.pv1Power = fill(current.pv1Power) { pickPower(["pv1", "mppt1", "mppt_1", "string_1"]) }
        updated.pv2Power = fill(current.pv2Power) { pickPower(["pv2", "mppt2", "mppt_2", "string_2"]) }
        updated.loadPower = fill(current.loadPower) {
            pickPower(["load_power", "house_load", "home_load", "consumption_power", "load"], exclude: ["daily", "today", "car", "ev", "pool", "washer", "dryer"])
        }
        updated.batteryPower = fill(current.batteryPower) {
            pickPower(["battery_power", "batt_power", "powerwall_battery"], exclude: ["car", "ev", "phone"])
        }
        updated.gridImportPower = fill(current.gridImportPower) {
            pickPower(["grid_import", "import_power", "import_from_grid", "grid_power"], exclude: ["export", "daily", "today"])
        }
        updated.gridExportPower = fill(current.gridExportPower) {
            pickPower(["grid_export", "export_power", "export_to_grid"], exclude: ["import", "daily", "today"])
        }
        updated.batterySoc = fill(current.batterySoc) {
            pick(
                sensors,
                deviceClass: "battery",
                anyOf: ["battery_level", "battery_soc", "battery_charge", "powerwall", "sungrow", "inverter", "home_battery"],
                exclude: ["phone", "watch", "tablet", "pixel", "iphone", "ipad", "car", "ev", "remote", "motion", "contact"],
                preferNumeric: true
            )
        }
        updated.batteryCapacity = fill(current.batteryCapacity) {
            pick(sensors, anyOf: ["battery_capacity"], exclude: ["car", "ev"])
        }
        updated.batterySoh = fill(current.batterySoh) {
            pick(sensors, anyOf: ["battery_soh", "state_of_health"], exclude: ["car", "ev"])
        }
        updated.batteryTemp = fill(current.batteryTemp) {
            pick(sensors, deviceClass: "temperature", anyOf: ["battery_temp", "inverter_battery"], exclude: ["phone", "car", "ev"])
        }
        updated.dailyPv = fill(current.dailyPv) { pickEnergy(["daily_pv", "pv_today", "solar_today", "daily_solar", "daily_pv_generation"]) }
        updated.dailyGridImport = fill(current.dailyGridImport) { pickEnergy(["daily_imported", "daily_grid_import", "grid_import_today"]) }
        updated.dailyGridExport = fill(current.dailyGridExport) { pickEnergy(["daily_export", "daily_grid_export", "grid_export_today"]) }
        updated.dailyBatteryCharge = fill(current.dailyBatteryCharge) { pickEnergy(["daily_battery_charge", "battery_charge_today"]) }
        updated.dailyBatteryDischarge = fill(current.dailyBatteryDischarge) { pickEnergy(["daily_battery_discharge", "battery_discharge_today"]) }
        updated.dailyLoad = fill(current.dailyLoad) { pickEnergy(["daily_load", "daily_direct_energy_consumption", "house_load_today", "daily_consumption"]) }
        updated.forecastToday = fill(current.forecastToday) { pickEnergy(["solcast_pv_forecast_forecast_today", "forecast_today", "energy_production_today"]) }
        updated.forecastRemaining = fill(current.forecastRemaining) { pickEnergy(["solcast_pv_forecast_forecast_remaining_today", "forecast_remaining", "remaining_today"]) }
        updated.forecastTomorrow = fill(current.forecastTomorrow) { pickEnergy(["solcast_pv_forecast_forecast_tomorrow", "forecast_tomorrow", "energy_production_tomorrow"]) }
        updated.forecastNow = fill(current.forecastNow) { pickPower(["solcast_pv_forecast_power_now", "power_now"]) }
        updated.forecastCurrentHour = fill(current.forecastCurrentHour) { pickEnergy(["energy_current_hour", "forecast_this_hour"]) }
        updated.forecastNextHour = fill(current.forecastNextHour) { pickEnergy(["energy_next_hour", "forecast_next_hour"]) }

        // Pool
        updated.poolHeater = fill(current.poolHeater) { pick(all.filter { $0.domain == "climate" }, anyOf: ["pool", "spa"]) }
        updated.poolWaterTemp = fill(current.poolWaterTemp) { pick(sensors, deviceClass: "temperature", anyOf: ["pool", "spa"], preferNumeric: true) }
        updated.poolPump = fill(current.poolPump) { pick(switches, mustContainAll: ["pool"], anyOf: ["pump", "filter"]) }
        updated.poolLights = fill(current.poolLights) { pick(all.filter { $0.domain == "light" || $0.domain == "switch" }, mustContainAll: ["pool"], anyOf: ["light"]) }
        updated.poolJets = fill(current.poolJets) { pick(switches, anyOf: ["pool_jet", "spa_jet", "jets"]) }
        updated.poolBubbles = fill(current.poolBubbles) { pick(switches, anyOf: ["bubble", "blower"]) }
        updated.poolPh = fill(current.poolPh) { pick(sensors, anyOf: ["pool_ph", "_ph"], exclude: ["setpoint", "phone", "phase", "photo", "graph"], preferNumeric: true) }
        updated.poolPhSetpoint = fill(current.poolPhSetpoint) { pick(all.filter { $0.domain == "number" || $0.domain == "sensor" }, anyOf: ["ph_setpoint", "ph_target"]) }
        updated.poolOrp = fill(current.poolOrp) { pick(sensors, anyOf: ["orp"], preferNumeric: true) }
        updated.poolChlorinator = fill(current.poolChlorinator) { pick(switches + sensors, anyOf: ["chlorinator", "chlorine"]) }
        updated.poolVacuum = fill(current.poolVacuum) { pick(all.filter { $0.domain == "vacuum" || $0.domain == "switch" }, anyOf: ["pool_vac", "pool_robot", "zodiac", "dolphin", "polaris"]) }

        // Appliances
        updated.coffeeSwitch = fill(current.coffeeSwitch) { pick(switches, anyOf: ["coffee", "espresso", "marzocco", "linea", "micra"]) }
        updated.coffeeSteamBoiler = fill(current.coffeeSteamBoiler) { pick(switches, anyOf: ["steam_boiler"]) }
        updated.coffeeBrewing = fill(current.coffeeBrewing) { pick(binaries, anyOf: ["brewing", "brew_active"]) }
        updated.coffeeTankEmpty = fill(current.coffeeTankEmpty) { pick(binaries, anyOf: ["water_tank", "tank_empty"]) }
        updated.washerSwitch = fill(current.washerSwitch) { pick(switches, anyOf: ["washer", "washing_machine"], exclude: ["dishwasher"]) }
        updated.washerPower = fill(current.washerPower) { pickPower(["washer", "washing_machine"], exclude: ["dishwasher"]) }
        updated.washerStatus = fill(current.washerStatus) { pick(sensors, anyOf: ["washer_status", "washing_machine_status", "washer_state"], exclude: ["dishwasher"]) }
        updated.washerRemaining = fill(current.washerRemaining) { pick(sensors, anyOf: ["washer_remaining", "washing_machine_remaining"], exclude: ["dishwasher"]) }
        updated.dryerRunning = fill(current.dryerRunning) { pick(binaries + switches, anyOf: ["dryer_running", "clothes_dryer_running"]) }
        updated.dryerPower = fill(current.dryerPower) { pickPower(["dryer"]) }
        updated.dryerStatus = fill(current.dryerStatus) { pick(sensors, anyOf: ["dryer_status", "dryer_state"]) }
        updated.dishwasherState = fill(current.dishwasherState) { pick(sensors, anyOf: ["dishwasher_operation_state", "dishwasher_state", "dishwasher_status"]) }
        updated.dishwasherPower = fill(current.dishwasherPower) { pickPower(["dishwasher"]) }
        updated.dishwasherFinishTime = fill(current.dishwasherFinishTime) { pick(sensors, anyOf: ["dishwasher_finish", "dishwasher_remaining"]) }
        updated.dishwasherDoor = fill(current.dishwasherDoor) { pick(binaries, anyOf: ["dishwasher_door"]) }

        // Weather & Air Quality
        updated.weatherEntity = fill(current.weatherEntity) {
            all.filter { $0.domain == "weather" }.sorted { $0.id < $1.id }.first?.id ?? ""
        }
        updated.aqiEntity = fill(current.aqiEntity) {
            let byDc = pick(sensors, deviceClass: "aqi", preferNumeric: true)
            return byDc.isBlank ? pick(sensors, anyOf: ["_aqi", "air_quality_index"], preferNumeric: true) : byDc
        }
        updated.pm25Entity = fill(current.pm25Entity) {
            let byDc = pick(sensors, deviceClass: "pm25", preferNumeric: true)
            return byDc.isBlank ? pick(sensors, anyOf: ["pm25", "pm2_5", "pm_2_5"], preferNumeric: true) : byDc
        }
        updated.uvEntity = fill(current.uvEntity) { pick(sensors, anyOf: ["uv_index", "max_uv"], preferNumeric: true) }

        // Security & Helpers
        updated.doorbellCamera = fill(current.doorbellCamera) { pick(all.filter { $0.domain == "camera" }, anyOf: ["doorbell", "front_door", "porch", "entry"]) }
        updated.broadcastScript = fill(current.broadcastScript) { pick(all.filter { $0.domain == "script" }, anyOf: ["broadcast", "announce"]) }

        updated = updated.withEvs(mergedEvs)
        return DetectionResult(config: updated, filledCount: count)
    }
}

private final class CompiledRegexCache: @unchecked Sendable {
    static let shared = CompiledRegexCache()

    private struct Key: Hashable {
        let pattern: String
        let caseInsensitive: Bool
    }

    private let lock = NSLock()
    private var cache: [Key: NSRegularExpression] = [:]

    func regex(pattern: String, caseInsensitive: Bool) -> NSRegularExpression? {
        let key = Key(pattern: pattern, caseInsensitive: caseInsensitive)
        lock.lock()
        if let hit = cache[key] {
            lock.unlock()
            return hit
        }
        lock.unlock()

        let opts: NSRegularExpression.Options = caseInsensitive ? [.caseInsensitive] : []
        guard let compiled = try? NSRegularExpression(pattern: pattern, options: opts) else {
            return nil
        }

        lock.lock()
        if cache.count >= 128 {
            cache.removeAll(keepingCapacity: true)
        }
        cache[key] = compiled
        lock.unlock()
        return compiled
    }
}

extension String {
    func removingPrefix(_ prefix: String) -> String {
        hasPrefix(prefix) ? String(dropFirst(prefix.count)) : self
    }

    func trimmingTrailing(_ char: Character) -> String {
        var copy = self
        while copy.last == char {
            copy.removeLast()
        }
        return copy
    }

    func capitalizingFirstLetter() -> String {
        guard let first = first else { return self }
        return first.uppercased() + dropFirst()
    }

    func replacingRegex(_ pattern: String, with replacement: String, caseInsensitive: Bool = false) -> String {
        guard let regex = CompiledRegexCache.shared.regex(pattern: pattern, caseInsensitive: caseInsensitive) else { return self }
        let range = NSRange(startIndex..., in: self)
        return regex.stringByReplacingMatches(in: self, options: [], range: range, withTemplate: replacement)
    }

    func matchesRegex(_ pattern: String) -> Bool {
        guard let regex = CompiledRegexCache.shared.regex(pattern: pattern, caseInsensitive: false) else { return false }
        let range = NSRange(startIndex..., in: self)
        return regex.firstMatch(in: self, options: [], range: range) != nil
    }
}
