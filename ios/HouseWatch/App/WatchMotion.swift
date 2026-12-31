import SwiftUI
import WatchKit

/// Unified watchOS motion & haptic tokens matching Android `WearMotion`, TV `TvMotion`, and iOS `HouseMotion`.
enum WatchMotionLevel: String, CaseIterable, Sendable {
    case full
    case reduced
    case still

    static func resolve(pref: String, osReduced: Bool) -> WatchMotionLevel {
        let raw = pref.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let chosen = WatchMotionLevel(rawValue: raw) ?? .full
        return (osReduced && chosen == .full) ? .reduced : chosen
    }
}

enum WatchMotion {
    static let micro: Double = 0.12
    static let fast: Double = 0.18
    static let base: Double = 0.28

    static func easeOut(duration: Double = base) -> Animation {
        .timingCurve(0.22, 1.0, 0.36, 1.0, duration: duration)
    }

    static let springTactile = Animation.spring(response: 0.26, dampingFraction: 0.85)
    static let springFocus = Animation.spring(response: 0.31, dampingFraction: 0.76)
    static let springSettle = Animation.spring(response: 0.41, dampingFraction: 0.90)

    @MainActor
    static func click() {
        WKInterfaceDevice.current().play(.click)
    }

    @MainActor
    static func confirm() {
        WKInterfaceDevice.current().play(.success)
    }

    @MainActor
    static func rotaryDetent() {
        WKInterfaceDevice.current().play(.directionUp)
    }
}
