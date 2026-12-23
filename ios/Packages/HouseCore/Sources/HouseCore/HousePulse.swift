import Foundation

/// Cross-platform mirror of Android's `HousePulseEngine` (6.2):
/// 5-state sensory grammar driving a subtle 4pt edge aura on the console shell.
public enum HousePulseState: Int, Sendable, Equatable {
    case calm = 0
    case surplus = 1
    case arriving = 2
    case openEntry = 3
    case alert = 4

    public var label: String {
        switch self {
        case .calm: return "Calm"
        case .surplus: return "Solar Surplus"
        case .arriving: return "Arriving Soon"
        case .openEntry: return "Entry Open"
        case .alert: return "Attention"
        }
    }

    public var hexRGB: UInt32 {
        switch self {
        case .calm: return 0x588DFF
        case .surplus: return 0x2FD494
        case .arriving: return 0xF2AE30
        case .openEntry: return 0xDF840C
        case .alert: return 0xF25F58
        }
    }

    public var breathDurationSec: Double {
        switch self {
        case .calm: return 4.2
        case .surplus: return 3.4
        case .arriving: return 2.6
        case .openEntry: return 1.9
        case .alert: return 1.1
        }
    }
}

public enum HousePulseEngine {
    public static func evaluate(
        hasUrgentAlert: Bool = false,
        hasOpenEntry: Bool = false,
        isSomeoneArrivingSoon: Bool = false,
        hasFreeSolarSurplus: Bool = false
    ) -> HousePulseState {
        if hasUrgentAlert { return .alert }
        if hasOpenEntry { return .openEntry }
        if isSomeoneArrivingSoon { return .arriving }
        if hasFreeSolarSurplus { return .surplus }
        return .calm
    }
}
