import Foundation

/// Pure cross-platform lighting dynamics helpers mirroring Android's `LightDynamics.kt`:
/// - Fade transition presets (`Instant`, `1s`, `3s`, `10s`, `45s`) attached via Home Assistant `transition`
/// - Solar-day circadian warmth & brightness curve with optional indoor illuminance (`lx`) daylight harvesting
/// - Touch gesture delta math and haptic detent detection (`10%`, `50%`, `100%`)
public enum LightDynamics {
    public static let fadePresetsSec: [Int] = [0, 1, 3, 10, 45]
    public static let detentPcts: [Int] = [10, 50, 100]

    public struct CircadianTarget: Sendable, Equatable {
        public let kelvin: Int
        public let brightnessPct: Int
        public let phaseLabel: String
        public let daylightDimDeltaPct: Int
        public let sourceLux: Double?

        public init(
            kelvin: Int,
            brightnessPct: Int,
            phaseLabel: String,
            daylightDimDeltaPct: Int = 0,
            sourceLux: Double? = nil
        ) {
            self.kelvin = kelvin
            self.brightnessPct = brightnessPct
            self.phaseLabel = phaseLabel
            self.daylightDimDeltaPct = daylightDimDeltaPct
            self.sourceLux = sourceLux
        }
    }

    public static func fadeLabel(seconds: Int) -> String {
        if seconds <= 0 { return "Instant" }
        if seconds < 60 { return "\(seconds)s" }
        return "\(seconds / 60)m"
    }

    public static func withTransition(_ base: [String: JSONValue], transitionSec: Int) -> [String: JSONValue] {
        guard transitionSec > 0 else { return base }
        var out = base
        out["transition"] = .int(Int64(transitionSec))
        return out
    }

    public static func kelvinLabel(_ kelvin: Int) -> String {
        if kelvin <= 2350 { return "Candle" }
        if kelvin <= 2900 { return "Warm" }
        if kelvin <= 3500 { return "Soft White" }
        if kelvin <= 4400 { return "Neutral" }
        return "Daylight"
    }

    public static func applyBrightnessDelta(startPct: Int, dragFraction: Double) -> Int {
        let raw = startPct + Int((dragFraction * 100.0).rounded())
        return min(100, max(1, raw))
    }

    public static func applyKelvinDelta(startKelvin: Int, upwardFraction: Double, minK: Int, maxK: Int) -> Int {
        let lo = min(6500, max(1800, minK))
        let hi = min(6500, max(lo + 100, maxK))
        let raw = startKelvin + Int((upwardFraction * Double(hi - lo)).rounded())
        let snapped = ((raw + 25) / 50) * 50
        return min(hi, max(lo, snapped))
    }

    public static func crossedDetent(prevPct: Int, nextPct: Int) -> Int? {
        if prevPct == nextPct { return nil }
        let lo = min(prevPct, nextPct)
        let hi = max(prevPct, nextPct)
        if let up = detentPcts.first(where: { d in d > lo && d <= hi && (prevPct < d || nextPct == d) }) {
            return up
        }
        return detentPcts.first(where: { d in prevPct > d && nextPct <= d })
    }

    public static func circadianTarget(
        hourFloat: Double,
        sunriseHour: Double = 6.5,
        sunsetHour: Double = 19.5,
        indoorLux: Double? = nil
    ) -> CircadianTarget {
        let h = ((hourFloat.truncatingRemainder(dividingBy: 24.0)) + 24.0).truncatingRemainder(dividingBy: 24.0)
        let solarNoon = (sunriseHour + sunsetHour) / 2.0
        let dayHalf = max(3.0, (sunsetHour - sunriseHour) / 2.0)
        let dayNorm: Double
        if h >= sunriseHour && h <= sunsetHour {
            let phase = min(1.0, max(-1.0, (h - solarNoon) / dayHalf))
            dayNorm = min(1.0, max(0.0, (cos(phase * .pi) + 1.0) / 2.0))
        } else {
            dayNorm = 0.0
        }

        let phaseLabel: String
        if h < sunriseHour - 0.5 { phaseLabel = "Night" }
        else if h < sunriseHour + 1.5 { phaseLabel = "Wake" }
        else if h < solarNoon + 2.5 { phaseLabel = "Daylight" }
        else if h < sunsetHour + 0.5 { phaseLabel = "Golden" }
        else if h < 22.0 { phaseLabel = "Evening" }
        else { phaseLabel = "Wind Down" }

        let nightBlendRaw: Double
        if h >= sunriseHour && h <= sunsetHour {
            nightBlendRaw = 1.0
        } else if h > sunsetHour && h <= sunsetHour + 3.0 {
            nightBlendRaw = 1.0 - (h - sunsetHour) / 3.0
        } else if h >= sunriseHour - 1.5 && h < sunriseHour {
            nightBlendRaw = (h - (sunriseHour - 1.5)) / 1.5
        } else {
            nightBlendRaw = 0.0
        }
        let nightBlend = min(1.0, max(0.0, nightBlendRaw))

        let rawKelvin = Int((2200.0 + 700.0 * nightBlend + 2100.0 * dayNorm).rounded())
        let snappedKelvin = min(5000, max(2200, ((rawKelvin + 25) / 50) * 50))
        let basePct = min(100, max(20, Int((24.0 + 36.0 * nightBlend + 40.0 * dayNorm).rounded())))

        let dimDelta: Int
        if let lux = indoorLux, lux >= 150.0 {
            let over = min(1.0, max(0.0, (lux - 150.0) / 450.0))
            dimDelta = -Int((over * 40.0).rounded())
        } else {
            dimDelta = 0
        }
        let adjustedPct = min(100, max(15, basePct + dimDelta))
        return CircadianTarget(
            kelvin: snappedKelvin,
            brightnessPct: adjustedPct,
            phaseLabel: phaseLabel,
            daylightDimDeltaPct: adjustedPct - basePct,
            sourceLux: indoorLux.flatMap { $0 >= 0.0 && !$0.isNaN ? $0 : nil }
        )
    }

    public static func resolveIndoorLux(
        areaId: String?,
        entities: [String: Entity],
        areaOf: [String: String]
    ) -> Double? {
        func isLux(_ e: Entity) -> Bool {
            guard e.domain == "sensor", e.available else { return false }
            let dc = (e.str("device_class") ?? "").lowercased()
            let unit = (e.str("unit_of_measurement") ?? "").lowercased()
            let idL = e.id.lowercased()
            if idL.contains("outdoor") || idL.contains("outside") || idL.contains("balcony") || idL.contains("garden") || idL.contains("roof") {
                return false
            }
            return dc == "illuminance" || unit == "lx" || unit == "lux"
        }

        if let areaId {
            let vals = entities.values
                .filter { areaOf[$0.id] == areaId && isLux($0) }
                .compactMap { Double($0.state) }
                .filter { $0 >= 0.0 && !$0.isNaN }
            if !vals.isEmpty {
                return vals.reduce(0.0, +) / Double(vals.count)
            }
        }
        let allVals = entities.values
            .filter { isLux($0) }
            .compactMap { Double($0.state) }
            .filter { $0 >= 0.0 && !$0.isNaN }
        guard !allVals.isEmpty else { return nil }
        return allVals.reduce(0.0, +) / Double(allVals.count)
    }
}
