import Foundation

// MARK: - Home Assistant Unit System & User Regional Preferences

public struct HaUnitSystem: Codable, Equatable, Hashable, Sendable {
    public var temperatureUnit: String
    public var lengthUnit: String
    public var windSpeedUnit: String
    public var pressureUnit: String
    public var precipUnit: String
    public var country: String
    public var fromGetConfig: Bool

    public init(
        temperatureUnit: String = "°C",
        lengthUnit: String = "km",
        windSpeedUnit: String = "km/h",
        pressureUnit: String = "hPa",
        precipUnit: String = "mm",
        country: String = "",
        fromGetConfig: Bool = false
    ) {
        self.temperatureUnit = temperatureUnit
        self.lengthUnit = lengthUnit
        self.windSpeedUnit = windSpeedUnit
        self.pressureUnit = pressureUnit
        self.precipUnit = precipUnit
        self.country = country
        self.fromGetConfig = fromGetConfig
    }

    public var isFahrenheit: Bool {
        temperatureUnit.range(of: "F", options: .caseInsensitive) != nil
    }

    public var isImperialDistance: Bool {
        lengthUnit.caseInsensitiveCompare("mi") == .orderedSame
    }

    public var isMphWind: Bool {
        windSpeedUnit.caseInsensitiveCompare("mph") == .orderedSame ||
            windSpeedUnit.caseInsensitiveCompare("mi/h") == .orderedSame
    }

    public static let metric = HaUnitSystem()
    public static let usImperial = HaUnitSystem(
        temperatureUnit: "°F",
        lengthUnit: "mi",
        windSpeedUnit: "mph",
        pressureUnit: "inHg",
        precipUnit: "in",
        country: "US"
    )

    static let usFahrenheitCountries: Set<String> = ["US", "BS", "KY", "LR", "PW", "FM", "MH"]
    static let twelveHourCountries: Set<String> = ["US", "CA", "AU", "NZ", "PH", "IN", "MX", "CO", "EG", "SA"]
    static let usEnglishCountries: Set<String> = ["US", "CA", "PH", "PR", "GU", "VI"]

    public static func fromGetConfig(_ obj: JSONObject?) -> HaUnitSystem {
        guard let obj else { return .metric }
        let us = obj.obj("unit_system")
        let country = (obj.str("country") ?? "").trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        let temp = us?.str("temperature")?.nilIfBlank ?? (usFahrenheitCountries.contains(country) ? "°F" : "°C")
        let len = us?.str("length")?.nilIfBlank ?? (["US", "GB", "UK"].contains(country) ? "mi" : "km")
        let wind = us?.str("wind_speed")?.nilIfBlank ?? (len.caseInsensitiveCompare("mi") == .orderedSame ? "mph" : "km/h")
        let press = us?.str("pressure")?.nilIfBlank ?? (country == "US" ? "inHg" : "hPa")
        let precip = us?.str("accumulated_precipitation")?.nilIfBlank ?? (country == "US" ? "in" : "mm")
        return HaUnitSystem(
            temperatureUnit: temp,
            lengthUnit: len,
            windSpeedUnit: wind,
            pressureUnit: press,
            precipUnit: precip,
            country: country,
            fromGetConfig: true
        )
    }
}

public struct ResolvedUnitPrefs: Equatable, Hashable, Sendable {
    public var isFahrenheit: Bool
    public var isImperialDistance: Bool
    public var use12HourClock: Bool
    public var isUsEnglish: Bool
    public var haIsFahrenheit: Bool
    public var country: String

    public init(
        isFahrenheit: Bool = false,
        isImperialDistance: Bool = false,
        use12HourClock: Bool = false,
        isUsEnglish: Bool = false,
        haIsFahrenheit: Bool = false,
        country: String = ""
    ) {
        self.isFahrenheit = isFahrenheit
        self.isImperialDistance = isImperialDistance
        self.use12HourClock = use12HourClock
        self.isUsEnglish = isUsEnglish
        self.haIsFahrenheit = haIsFahrenheit
        self.country = country
    }

    public var tempUnit: String { isFahrenheit ? "°F" : "°C" }
    public var windUnit: String { isImperialDistance ? "mph" : "km/h" }
    public var distanceUnit: String { isImperialDistance ? "mi" : "km" }
    public var pressureUnit: String { isImperialDistance ? "inHg" : "hPa" }
    public var precipUnit: String { isImperialDistance ? "in" : "mm" }

    public static let prefAuto = "auto"
    public static let prefMetric = "metric"
    public static let prefImperial = "imperial"

    public static let clockAuto = "auto"
    public static let clock12h = "12h"
    public static let clock24h = "24h"

    public static let langAuto = "auto"
    public static let langEnUs = "en-US"
    public static let langEnAu = "en-AU"
    public static let langEnGb = "en-GB"

    public static let metric = ResolvedUnitPrefs()
    public static let usImperial = ResolvedUnitPrefs(
        isFahrenheit: true,
        isImperialDistance: true,
        use12HourClock: true,
        isUsEnglish: true,
        haIsFahrenheit: true,
        country: "US"
    )

    public static func resolve(
        config: AppConfig,
        haUnitSystem: HaUnitSystem = .metric,
        localeRegionCode: String? = Locale.current.region?.identifier
    ) -> ResolvedUnitPrefs {
        let localeCountry = (localeRegionCode ?? "").uppercased()
        let uPref = config.unitSystemPref.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let isF: Bool = {
            switch uPref {
            case prefImperial: return true
            case prefMetric: return false
            default:
                return haUnitSystem.isFahrenheit ||
                    (!haUnitSystem.fromGetConfig && haUnitSystem.country.isEmpty && HaUnitSystem.usFahrenheitCountries.contains(localeCountry))
            }
        }()
        let isImpDist: Bool = {
            switch uPref {
            case prefImperial: return true
            case prefMetric: return false
            default:
                return haUnitSystem.isImperialDistance ||
                    (!haUnitSystem.fromGetConfig && haUnitSystem.country.isEmpty && ["US", "GB", "UK"].contains(localeCountry))
            }
        }()
        let cPref = config.clockFormatPref.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let use12: Bool = {
            switch cPref {
            case clock12h: return true
            case clock24h: return false
            default:
                let c = haUnitSystem.country.isEmpty ? localeCountry : haUnitSystem.country
                return HaUnitSystem.twelveHourCountries.contains(c)
            }
        }()
        let eVar = config.englishVariant.trimmingCharacters(in: .whitespacesAndNewlines)
        let usEng: Bool = {
            if eVar.caseInsensitiveCompare(langEnUs) == .orderedSame { return true }
            if eVar.caseInsensitiveCompare(langEnAu) == .orderedSame || eVar.caseInsensitiveCompare(langEnGb) == .orderedSame { return false }
            let c = haUnitSystem.country.isEmpty ? localeCountry : haUnitSystem.country
            return HaUnitSystem.usEnglishCountries.contains(c)
        }()
        return ResolvedUnitPrefs(
            isFahrenheit: isF,
            isImperialDistance: isImpDist,
            use12HourClock: use12,
            isUsEnglish: usEng,
            haIsFahrenheit: haUnitSystem.isFahrenheit,
            country: haUnitSystem.country
        )
    }
}

public enum HouseUnits {
    private static let kmhToMph = 0.621371
    private static let hpaToInHg = 0.02952998
    private static let mmToIn = 0.0393701

    public static func cToF(_ c: Double) -> Double { c * 9.0 / 5.0 + 32.0 }
    public static func fToC(_ f: Double) -> Double { (f - 32.0) * 5.0 / 9.0 }

    public static func cDeltaToDisplay(_ deltaC: Double, isFahrenheit: Bool) -> Double {
        isFahrenheit ? deltaC * 9.0 / 5.0 : deltaC
    }

    public static func isFahrenheitUnit(_ unit: String?, defaultIsF: Bool = false) -> Bool {
        let clean = (unit ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.isEmpty { return defaultIsF }
        if clean.range(of: "F", options: .caseInsensitive) != nil { return true }
        if clean.range(of: "C", options: .caseInsensitive) != nil { return false }
        return defaultIsF
    }

    public static func isEntityFahrenheit(_ entity: Entity?, haDefaultIsF: Bool = false) -> Bool {
        isFahrenheitUnit(entity?.str("unit_of_measurement") ?? entity?.str("temperature_unit"), defaultIsF: haDefaultIsF)
    }

    public static func tempToC(_ raw: Double, entityUnit: String? = nil, haDefaultIsF: Bool = false) -> Double {
        isFahrenheitUnit(entityUnit, defaultIsF: haDefaultIsF) ? fToC(raw) : raw
    }

    public static func cToEntityUnit(_ tempC: Double, entityUnit: String? = nil, haDefaultIsF: Bool = false) -> Double {
        if isFahrenheitUnit(entityUnit, defaultIsF: haDefaultIsF) {
            return cToF(tempC).rounded()
        }
        return (tempC * 2.0).rounded() / 2.0
    }

    public static func cToDisplay(_ tempC: Double, isFahrenheit: Bool) -> Double {
        isFahrenheit ? cToF(tempC) : tempC
    }

    public static func entityTempToDisplay(_ raw: Double, entityUnit: String?, prefs: ResolvedUnitPrefs) -> Double {
        cToDisplay(tempToC(raw, entityUnit: entityUnit, haDefaultIsF: prefs.haIsFahrenheit), isFahrenheit: prefs.isFahrenheit)
    }

    public static func formatDisplayTemp(
        _ displayVal: Double,
        decimals: Int = 0,
        includeUnit: Bool = true,
        isFahrenheit: Bool = false
    ) -> String {
        let suffix = includeUnit ? (isFahrenheit ? "°F" : "°C") : "°"
        if decimals <= 0 {
            return "\(Int(displayVal.rounded()))\(suffix)"
        }
        return String(format: "%.\(decimals)f%@", displayVal, suffix)
    }

    public static func formatCanonicalTempC(
        _ tempC: Double,
        prefs: ResolvedUnitPrefs,
        decimals: Int = 0,
        includeUnit: Bool = true
    ) -> String {
        formatDisplayTemp(
            cToDisplay(tempC, isFahrenheit: prefs.isFahrenheit),
            decimals: decimals,
            includeUnit: includeUnit,
            isFahrenheit: prefs.isFahrenheit
        )
    }

    public static func formatEntityTemp(
        _ raw: Double,
        entityUnit: String?,
        prefs: ResolvedUnitPrefs,
        decimals: Int = 0,
        includeUnit: Bool = true
    ) -> String {
        formatDisplayTemp(
            entityTempToDisplay(raw, entityUnit: entityUnit, prefs: prefs),
            decimals: decimals,
            includeUnit: includeUnit,
            isFahrenheit: prefs.isFahrenheit
        )
    }

    public static func climateMinMaxStep(_ entity: Entity, haDefaultIsF: Bool = false) -> (min: Double, max: Double, step: Double) {
        let isF = isEntityFahrenheit(entity, haDefaultIsF: haDefaultIsF) ||
            ((entity.double("min_temp") ?? 0) > 40.0 || (entity.double("max_temp") ?? 0) > 45.0)
        let lo = entity.double("min_temp") ?? (isF ? 50.0 : 16.0)
        let hi = max(entity.double("max_temp") ?? (isF ? 90.0 : 30.0), lo + (isF ? 2.0 : 1.0))
        let step = entity.double("target_temp_step") ?? (isF ? 1.0 : 0.5)
        return (lo, hi, step)
    }

    public static func speedToKmh(_ raw: Double, unit: String?, haDefaultIsMph: Bool = false) -> Double {
        switch (unit ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "mph", "mi/h": return raw / kmhToMph
        case "m/s": return raw * 3.6
        case "kn", "kts": return raw * 1.852
        case "km/h", "kmh", "kph": return raw
        default: return haDefaultIsMph ? raw / kmhToMph : raw
        }
    }

    public static func kmhToDisplay(_ kmh: Double, imperial: Bool) -> Double {
        imperial ? kmh * kmhToMph : kmh
    }

    public static func formatSpeedKmh(_ kmh: Double, imperial: Bool) -> String {
        imperial ? "\(Int(kmhToDisplay(kmh, imperial: true).rounded())) mph" : "\(Int(kmh.rounded())) km/h"
    }

    public static func distanceToKm(_ raw: Double, unit: String?, haDefaultIsMiles: Bool = false) -> Double {
        switch (unit ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "mi", "mile", "miles": return raw / kmhToMph
        case "m": return raw / 1000.0
        case "km": return raw
        default: return haDefaultIsMiles ? raw / kmhToMph : raw
        }
    }

    public static func kmToDisplay(_ km: Double, imperial: Bool) -> Double {
        imperial ? km * kmhToMph : km
    }

    public static func formatDistanceKm(_ km: Double, imperial: Bool, decimals: Int = 0) -> String {
        let v = kmToDisplay(km, imperial: imperial)
        let unit = imperial ? "mi" : "km"
        if decimals <= 0 {
            return "\(Int(v.rounded())) \(unit)"
        }
        return String(format: "%.\(decimals)f %@", v, unit)
    }

    public static func pressureToHpa(_ raw: Double, unit: String?) -> Double {
        switch (unit ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "inhg": return raw / hpaToInHg
        case "psi": return raw * 68.9476
        case "kpa": return raw * 10.0
        default: return raw
        }
    }

    public static func formatPressure(_ raw: Double, unit: String?, imperial: Bool) -> String {
        let hpa = pressureToHpa(raw, unit: unit)
        if imperial {
            return String(format: "%.2f inHg", hpa * hpaToInHg)
        }
        return "\(Int(hpa.rounded())) hPa"
    }

    public static func formatRainMm(_ mm: Double, imperial: Bool) -> String {
        imperial ? String(format: "%.2f in", mm * mmToIn) : String(format: "%.1f mm", mm)
    }

    public static func formatClockHm(epochMs: Int64, timeZone: TimeZone = .current, use12Hour: Bool = false) -> String {
        let d = Date(timeIntervalSince1970: Double(epochMs) / 1000.0)
        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.timeZone = timeZone
        fmt.dateFormat = use12Hour ? "h:mm a" : "HH:mm"
        return fmt.string(from: d)
    }

    public static func formatClockString(_ hhmm24: String, use12Hour: Bool) -> String {
        guard use12Hour else { return hhmm24 }
        let parts = hhmm24.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: ":")
        guard parts.count >= 2, let h = Int(parts[0]), let m = Int(parts[1].prefix(2)) else { return hhmm24 }
        let amPm = h < 12 ? "AM" : "PM"
        let h12 = h == 0 ? 12 : (h > 12 ? h - 12 : h)
        return String(format: "%d:%02d %@", h12, m, amPm)
    }

    public static func regionalTerm(_ prefs: ResolvedUnitPrefs, us: String, intl: String) -> String {
        prefs.isUsEnglish ? us : intl
    }
}

public struct RegionalTariffPreset: Identifiable, Equatable, Sendable {
    public var id: String
    public var label: String
    public var currencySymbol: String
    public var flatRate: Double
    public var feedInRate: Double
    public var dailySupply: Double
    public var useTou: Bool
    public var importWindows: [TariffWindow]
    public var exportWindows: [TariffWindow]

    public init(
        id: String,
        label: String,
        currencySymbol: String,
        flatRate: Double,
        feedInRate: Double,
        dailySupply: Double,
        useTou: Bool,
        importWindows: [TariffWindow],
        exportWindows: [TariffWindow] = []
    ) {
        self.id = id
        self.label = label
        self.currencySymbol = currencySymbol
        self.flatRate = flatRate
        self.feedInRate = feedInRate
        self.dailySupply = dailySupply
        self.useTou = useTou
        self.importWindows = importWindows
        self.exportWindows = exportWindows
    }
}

public enum TariffPresets {
    public static let all: [RegionalTariffPreset] = [
        RegionalTariffPreset(
            id: "flat",
            label: "Flat Rate",
            currencySymbol: "$",
            flatRate: 0.32,
            feedInRate: 0.05,
            dailySupply: 1.10,
            useTou: false,
            importWindows: []
        ),
        RegionalTariffPreset(
            id: "us_flat",
            label: "US Flat",
            currencySymbol: "$",
            flatRate: 0.17,
            feedInRate: 0.06,
            dailySupply: 0.45,
            useTou: false,
            importWindows: []
        ),
        RegionalTariffPreset(
            id: "us_tou",
            label: "US TOU",
            currencySymbol: "$",
            flatRate: 0.22,
            feedInRate: 0.06,
            dailySupply: 0.50,
            useTou: true,
            importWindows: [
                TariffWindow(label: "Off-Peak", startHour: 21, endHour: 16, ratePerKwh: 0.16),
                TariffWindow(label: "Peak", startHour: 16, endHour: 21, ratePerKwh: 0.46),
            ]
        ),
        RegionalTariffPreset(
            id: "ca_nem3",
            label: "CA NEM 3.0",
            currencySymbol: "$",
            flatRate: 0.34,
            feedInRate: 0.04,
            dailySupply: 0.55,
            useTou: true,
            importWindows: [
                TariffWindow(label: "Super Off-Peak", startHour: 9, endHour: 14, ratePerKwh: 0.14),
                TariffWindow(label: "Off-Peak", startHour: 21, endHour: 9, ratePerKwh: 0.28),
                TariffWindow(label: "Mid-Peak", startHour: 14, endHour: 16, ratePerKwh: 0.36),
                TariffWindow(label: "Peak", startHour: 16, endHour: 21, ratePerKwh: 0.56),
            ],
            exportWindows: [
                TariffWindow(label: "Low Solar Export", startHour: 9, endHour: 16, ratePerKwh: 0.02),
                TariffWindow(label: "Evening Export", startHour: 16, endHour: 21, ratePerKwh: 0.18),
                TariffWindow(label: "Base Export", startHour: 21, endHour: 9, ratePerKwh: 0.04),
            ]
        ),
        RegionalTariffPreset(
            id: "canada_tou",
            label: "Canada TOU",
            currencySymbol: "C$",
            flatRate: 0.14,
            feedInRate: 0.06,
            dailySupply: 0.90,
            useTou: true,
            importWindows: [
                TariffWindow(label: "Ultra-Low", startHour: 23, endHour: 7, ratePerKwh: 0.03),
                TariffWindow(label: "Off-Peak", startHour: 19, endHour: 23, ratePerKwh: 0.09),
                TariffWindow(label: "Mid-Peak", startHour: 7, endHour: 16, ratePerKwh: 0.13),
                TariffWindow(label: "On-Peak", startHour: 16, endHour: 19, ratePerKwh: 0.28),
            ]
        ),
        RegionalTariffPreset(
            id: "au_tou",
            label: "AU TOU",
            currencySymbol: "A$",
            flatRate: 0.34,
            feedInRate: 0.05,
            dailySupply: 1.15,
            useTou: true,
            importWindows: [
                TariffWindow(label: "Off-Peak", startHour: 22, endHour: 7, ratePerKwh: 0.22),
                TariffWindow(label: "Shoulder", startHour: 7, endHour: 15, ratePerKwh: 0.30),
                TariffWindow(label: "Peak", startHour: 15, endHour: 21, ratePerKwh: 0.54),
                TariffWindow(label: "Shoulder", startHour: 21, endHour: 22, ratePerKwh: 0.30),
            ]
        ),
        RegionalTariffPreset(
            id: "solar_sponge",
            label: "Solar Sponge",
            currencySymbol: "A$",
            flatRate: 0.34,
            feedInRate: 0.05,
            dailySupply: 1.15,
            useTou: true,
            importWindows: [
                TariffWindow(label: "Free Solar", startHour: 11, endHour: 14, ratePerKwh: 0.0),
                TariffWindow(label: "Peak", startHour: 16, endHour: 21, ratePerKwh: 0.56),
                TariffWindow(label: "Off-Peak", startHour: 21, endHour: 11, ratePerKwh: 0.25),
            ]
        ),
        RegionalTariffPreset(
            id: "uk_ev",
            label: "UK / EV Night",
            currencySymbol: "£",
            flatRate: 0.245,
            feedInRate: 0.15,
            dailySupply: 0.60,
            useTou: true,
            importWindows: [
                TariffWindow(label: "EV Cheap", startHour: 0, endHour: 6, ratePerKwh: 0.075),
                TariffWindow(label: "Day", startHour: 6, endHour: 24, ratePerKwh: 0.245),
            ]
        ),
    ]
}
