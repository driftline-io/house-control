import SwiftUI
import HouseCore

/// Explicit user-selectable motion tier matching Android `MotionLevel` (`Full`, `Reduced`, `Still`).
enum MotionLevel: String, CaseIterable, Sendable {
    case full = "full"
    case reduced = "reduced"
    case still = "still"

    var label: String {
        switch self {
        case .full: return "Full"
        case .reduced: return "Reduced"
        case .still: return "Still"
        }
    }

    static func resolve(pref: String, osReduced: Bool) -> MotionLevel {
        let raw = pref.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let chosen = MotionLevel(rawValue: raw) ?? .full
        return (osReduced && chosen == .full) ? .reduced : chosen
    }
}

private struct HouseMotionLevelKey: EnvironmentKey {
    static let defaultValue: MotionLevel = .full
}

private struct AmbientOpticsEnvironmentKey: EnvironmentKey {
    static let defaultValue = AmbientOpticsEngine.SurfaceRimSpec()
}

extension EnvironmentValues {
    var houseMotionLevel: MotionLevel {
        get { self[HouseMotionLevelKey.self] }
        set { self[HouseMotionLevelKey.self] = newValue }
    }

    var ambientOptics: AmbientOpticsEngine.SurfaceRimSpec {
        get { self[AmbientOpticsEnvironmentKey.self] }
        set { self[AmbientOpticsEnvironmentKey.self] = newValue }
    }
}

/// Unified cross-platform motion tokens matching Android `Motion.kt`, Google TV, and Wear OS.
enum HouseMotion {
    static let micro: Double = 0.12
    static let fast: Double = 0.18
    static let base: Double = 0.28
    static let slow: Double = 0.48
    static let leave: Double = 0.14
    static let ambientAuto: Double = 0.95
    static let holdConfirm: Double = 0.90

    static func easeOut(duration: Double = base) -> Animation {
        .timingCurve(0.22, 1.0, 0.36, 1.0, duration: duration)
    }

    static func easeIn(duration: Double = leave) -> Animation {
        .timingCurve(0.4, 0.0, 1.0, 1.0, duration: duration)
    }

    static func easeSheet(duration: Double = base) -> Animation {
        .timingCurve(0.32, 0.72, 0.0, 1.0, duration: duration)
    }

    static func easeBreath(duration: Double) -> Animation {
        .timingCurve(0.37, 0.0, 0.63, 1.0, duration: duration)
    }

    /// Crisp press / detent spring (matches Android k=580, damping=0.85).
    static let springTactile = Animation.spring(response: 0.26, dampingFraction: 0.85)
    /// Interactive focus / pill selection spring (matches Android k=420, damping=0.76).
    static let springFocus = Animation.spring(response: 0.31, dampingFraction: 0.76)
    /// Dial / gauge / card settle spring (matches Android k=240, damping=0.90).
    static let springSettle = Animation.spring(response: 0.41, dampingFraction: 0.90)
    /// Critically damped tint transition for tabs, pills, and mode chips.
    static let springColor = Animation.spring(response: 0.29, dampingFraction: 1.0)

    /// Shared semantic telemetry accent tokens matching Android & TV.
    static let evRoseRGB: (Double, Double, Double) = (0.925, 0.431, 0.541) // #EC6E8A
    static let evRose = Color(hex: 0xEC6E8A)
    static let gridImport = Color(hex: 0x4DB6F2)
    static let gridExport = Color(hex: 0x9387F7)

    static func tabTransition(reduced: Bool) -> AnyTransition {
        if reduced {
            return .opacity
        }
        return .asymmetric(
            insertion: .opacity.combined(with: .scale(scale: 0.992)),
            removal: .opacity.combined(with: .scale(scale: 0.99))
        )
    }

    static func ambientSlideTransition(direction: CGFloat, reduced: Bool) -> AnyTransition {
        if reduced {
            return .opacity
        }
        let dir = direction >= 0 ? 1.0 : -1.0
        return .asymmetric(
            insertion: .opacity.combined(with: .offset(x: 28 * dir)),
            removal: .opacity.combined(with: .offset(x: -22 * dir))
        )
    }

    static func areaPushTransition(reduced: Bool) -> AnyTransition {
        if reduced {
            return .opacity
        }
        return .asymmetric(
            insertion: .opacity.combined(with: .scale(scale: 0.94)),
            removal: .opacity.combined(with: .scale(scale: 0.96))
        )
    }
}
