import Foundation

/// Per-device customizable cards displayed on the Overview tab (parity with Android `DEFAULT_OVERVIEW_CARDS`).
public enum OverviewCardId: String, CaseIterable, Codable, Identifiable, Hashable, Sendable {
    case predictiveActions = "predictive_actions"
    case lifeModes = "life_modes"
    case careHome = "care_home"
    case petGuardian = "pet_guardian"
    case kidRoutines = "kid_routines"
    case passTheBaton = "pass_baton"
    case sharedAppliances = "shared_appliances"
    case fridgeBoard = "fridge_board"
    case mouldWatch = "mould_watch"
    case house3D = "house_3d"
    case quickActions = "quick_actions"
    case savedMoods = "saved_moods"
    case pinnedFavorites = "pinned_favorites"
    case activeRooms = "active_rooms"
    case familyNotes = "family_notes"
    case exploreHome = "explore_home"

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .predictiveActions: return "Right Now Actions"
        case .lifeModes: return "Life-Event Modes"
        case .careHome: return "Care-Home Peace of Mind"
        case .petGuardian: return "Pet Thermal Guardian"
        case .kidRoutines: return "Kids' Routines"
        case .passTheBaton: return "Pass the Baton"
        case .sharedAppliances: return "Shared Appliance Queue"
        case .fridgeBoard: return "Kitchen Fridge Board"
        case .mouldWatch: return "Mould & Condensation Watch"
        case .house3D: return "House Plan"
        case .quickActions: return "Quick Actions"
        case .savedMoods: return "Saved Moods"
        case .pinnedFavorites: return "Pinned Favorites"
        case .activeRooms: return "Active Right Now Rooms"
        case .familyNotes: return "Family Notes"
        case .exploreHome: return "Explore Home Grid"
        }
    }

    public var symbolName: String {
        switch self {
        case .predictiveActions: return "sparkles"
        case .lifeModes: return "slider.horizontal.3"
        case .careHome: return "heart.text.square.fill"
        case .petGuardian: return "pawprint.fill"
        case .kidRoutines: return "figure.and.child.holdinghands"
        case .passTheBaton: return "checklist"
        case .sharedAppliances: return "washer.fill"
        case .fridgeBoard: return "scribble.variable"
        case .mouldWatch: return "drop.triangle.fill"
        case .house3D: return "cube.transparent.fill"
        case .quickActions: return "bolt.circle.fill"
        case .savedMoods: return "wand.and.stars"
        case .pinnedFavorites: return "star.fill"
        case .activeRooms: return "square.grid.2x2.fill"
        case .familyNotes: return "note.text"
        case .exploreHome: return "rectangle.grid.2x2.fill"
        }
    }

    public var isConditional: Bool {
        switch self {
        case .quickActions, .pinnedFavorites, .exploreHome, .lifeModes, .fridgeBoard:
            return false
        default:
            return true
        }
    }

    public static let defaultOrder: [OverviewCardId] = Array(Self.allCases)

    /// Ensures every card appears exactly once, preserving valid user order and appending newly added cards.
    public static func normalizedOrder(_ raw: [String]) -> [OverviewCardId] {
        var seen = Set<OverviewCardId>()
        var result: [OverviewCardId] = []
        result.reserveCapacity(defaultOrder.count)
        for key in raw {
            if let card = OverviewCardId(rawValue: key), seen.insert(card).inserted {
                result.append(card)
            }
        }
        for card in defaultOrder where seen.insert(card).inserted {
            result.append(card)
        }
        return result
    }

    public static func normalizedHidden(_ raw: [String]) -> Set<OverviewCardId> {
        Set(raw.compactMap(OverviewCardId.init(rawValue:)))
    }

    public static func visibleOrder(order: [OverviewCardId], hidden: Set<OverviewCardId>) -> [OverviewCardId] {
        normalizedOrder(order.map(\.rawValue)).filter { !hidden.contains($0) }
    }
}
