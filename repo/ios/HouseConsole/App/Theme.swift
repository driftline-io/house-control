import SwiftUI
import UIKit
import HouseCore

// MARK: - Theme Mode & Tokens

enum ThemeMode: String, CaseIterable, Identifiable, Sendable {
    case auto = "auto"
    case light = "light"
    case dark = "dark"
    case dim = "dim"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .auto: return "Auto"
        case .light: return "Light"
        case .dark: return "Dark"
        case .dim: return "Dim"
        }
    }

    var symbolName: String {
        switch self {
        case .auto: return "circle.lefthalf.filled"
        case .light: return "sun.max.fill"
        case .dark: return "moon.stars.fill"
        case .dim: return "moon.zzz.fill"
        }
    }
}

/// Visual tokens matching Android `Wc.kt` ("A2 Luminous Stone" light, dark, and night "Dim",
/// plus WCAG 2.1 AA high-contrast "A2+" variants when Increased Contrast is enabled).
struct WcTokens: Equatable, Sendable {
    let isDark: Bool
    let isDim: Bool
    let highContrast: Bool
    let canvas: Color
    let surface: Color
    let sunken: Color
    let ink: Color
    let inkMuted: Color
    let inkDim: Color
    let accent: Color
    let accent2: Color
    let alert: Color
    let amber: Color
    let solar: Color
    let lights: Color
    let battery: Color
    let cool: Color
    let house: Color
    let export: Color
    let ev: Color
    let fillSolar: Color
    let fillLights: Color
    let fillBattery: Color
    let fillCool: Color
    let fillHouse: Color
    let fillExport: Color
    let onAccent: Color
    let onAlert: Color
    let onLights: Color
    let onSolar: Color
    let onBattery: Color
    let border: Color
    let dockBg: Color
    let dockInk: Color
    let dockInkMuted: Color

    var colorScheme: ColorScheme { isDark ? .dark : .light }

    static let amberHex = Color(hex: 0xDF840C)
    static let skyHex = Color(hex: 0x4DB6F2)
    static let greenHex = Color(hex: 0x2FD494)

    static let light = WcTokens(
        isDark: false,
        isDim: false,
        highContrast: false,
        canvas: Color(hex: 0xF4F5F7),
        surface: Color(hex: 0xFFFFFF),
        sunken: Color(hex: 0xEFF0F2),
        ink: Color(hex: 0x111315),
        inkMuted: Color(hex: 0x52565E),
        inkDim: Color(hex: 0x8A8F98),
        accent: Color(hex: 0x2155DB),
        accent2: Color(hex: 0x119B67),
        alert: Color(hex: 0xD93832),
        amber: Color(hex: 0xDF840C),
        solar: Color(hex: 0xDF840C),
        lights: Color(hex: 0xE48C12),
        battery: Color(hex: 0x13A46D),
        cool: Color(hex: 0x1684C4),
        house: Color(hex: 0x2C6CE0),
        export: Color(hex: 0x6C5CE0),
        ev: Color(hex: 0xCE4D69),
        fillSolar: Color(hex: 0xDF840C),
        fillLights: Color(hex: 0xE48C12),
        fillBattery: Color(hex: 0x13A46D),
        fillCool: Color(hex: 0x1684C4),
        fillHouse: Color(hex: 0x2C6CE0),
        fillExport: Color(hex: 0x6C5CE0),
        onAccent: .white,
        onAlert: .white,
        onLights: .white,
        onSolar: .white,
        onBattery: .white,
        border: Color(hex: 0x111315).opacity(0.10),
        dockBg: Color(hex: 0x111315).opacity(0.95),
        dockInk: Color(hex: 0xF4F5F7),
        dockInkMuted: Color(hex: 0x92969E)
    )

    static let lightHighContrast = WcTokens(
        isDark: false,
        isDim: false,
        highContrast: true,
        canvas: Color(hex: 0xF4F5F7),
        surface: Color(hex: 0xFFFFFF),
        sunken: Color(hex: 0xEFF0F2),
        ink: Color(hex: 0x111315),
        inkMuted: Color(hex: 0x52565E),
        inkDim: Color(hex: 0x5F636B),
        accent: Color(hex: 0x1E4ED8),
        accent2: Color(hex: 0x0A724C),
        alert: Color(hex: 0xBC2522),
        amber: Color(hex: 0x945403),
        solar: Color(hex: 0x945403),
        lights: Color(hex: 0x945403),
        battery: Color(hex: 0x0A724C),
        cool: Color(hex: 0x0D67A3),
        house: Color(hex: 0x1E4ED8),
        export: Color(hex: 0x5A48CE),
        ev: Color(hex: 0xAD314E),
        fillSolar: Color(hex: 0xC26E04),
        fillLights: Color(hex: 0xC26E04),
        fillBattery: Color(hex: 0x109463),
        fillCool: Color(hex: 0x1684C4),
        fillHouse: Color(hex: 0x2C6CE0),
        fillExport: Color(hex: 0x6C5CE0),
        onAccent: .white,
        onAlert: .white,
        onLights: .white,
        onSolar: .white,
        onBattery: .white,
        border: Color(hex: 0x111315).opacity(0.16),
        dockBg: Color(hex: 0x111315).opacity(0.96),
        dockInk: Color(hex: 0xF4F5F7),
        dockInkMuted: Color(hex: 0xB0B4BC)
    )

    static let dark = WcTokens(
        isDark: true,
        isDim: false,
        highContrast: false,
        canvas: Color(hex: 0x090A0C),
        surface: Color(hex: 0x131519),
        sunken: Color(hex: 0x1C1F26),
        ink: Color(hex: 0xF4F5F7),
        inkMuted: Color(hex: 0x9D9B95),
        inkDim: Color(hex: 0x63625D),
        accent: Color(hex: 0x588DFF),
        accent2: Color(hex: 0x2FD494),
        alert: Color(hex: 0xF25F58),
        amber: Color(hex: 0xF2AE30),
        solar: Color(hex: 0xF2AE30),
        lights: Color(hex: 0xF2AE30),
        battery: Color(hex: 0x2FD494),
        cool: Color(hex: 0x4DB6F2),
        house: Color(hex: 0x649EFF),
        export: Color(hex: 0x9387F7),
        ev: Color(hex: 0xEC6E8A),
        fillSolar: Color(hex: 0xF2AE30),
        fillLights: Color(hex: 0xF2AE30),
        fillBattery: Color(hex: 0x2FD494),
        fillCool: Color(hex: 0x4DB6F2),
        fillHouse: Color(hex: 0x649EFF),
        fillExport: Color(hex: 0x9387F7),
        onAccent: Color(hex: 0x090A0C),
        onAlert: Color(hex: 0x090A0C),
        onLights: Color(hex: 0x090A0C),
        onSolar: Color(hex: 0x090A0C),
        onBattery: Color(hex: 0x090A0C),
        border: Color.white.opacity(0.11),
        dockBg: Color(hex: 0x101215).opacity(0.95),
        dockInk: Color(hex: 0xF4F5F7),
        dockInkMuted: Color(hex: 0x74726C)
    )

    static let darkHighContrast = WcTokens(
        isDark: true,
        isDim: false,
        highContrast: true,
        canvas: Color(hex: 0x090A0C),
        surface: Color(hex: 0x131519),
        sunken: Color(hex: 0x1C1F26),
        ink: Color(hex: 0xF4F5F7),
        inkMuted: Color(hex: 0x9D9B95),
        inkDim: Color(hex: 0x8E8C86),
        accent: Color(hex: 0x6696FF),
        accent2: Color(hex: 0x2FD494),
        alert: Color(hex: 0xF2646D),
        amber: Color(hex: 0xF4BA42),
        solar: Color(hex: 0xF4BA42),
        lights: Color(hex: 0xF4BA42),
        battery: Color(hex: 0x2FD494),
        cool: Color(hex: 0x4DB6F2),
        house: Color(hex: 0x6696FF),
        export: Color(hex: 0x9A8EF8),
        ev: Color(hex: 0xF07893),
        fillSolar: Color(hex: 0xF4BA42),
        fillLights: Color(hex: 0xF4BA42),
        fillBattery: Color(hex: 0x2FD494),
        fillCool: Color(hex: 0x4DB6F2),
        fillHouse: Color(hex: 0x6696FF),
        fillExport: Color(hex: 0x9A8EF8),
        onAccent: Color(hex: 0x090A0C),
        onAlert: Color(hex: 0x090A0C),
        onLights: Color(hex: 0x090A0C),
        onSolar: Color(hex: 0x090A0C),
        onBattery: Color(hex: 0x090A0C),
        border: Color.white.opacity(0.14),
        dockBg: Color(hex: 0x101215).opacity(0.96),
        dockInk: Color(hex: 0xF4F5F7),
        dockInkMuted: Color(hex: 0x9D9B95)
    )

    static let dim = WcTokens(
        isDark: true,
        isDim: true,
        highContrast: false,
        canvas: Color(hex: 0x050607),
        surface: Color(hex: 0x0C0E11),
        sunken: Color(hex: 0x13161B),
        ink: Color(hex: 0xC5C8CE),
        inkMuted: Color(hex: 0x7A7872),
        inkDim: Color(hex: 0x4E4D49),
        accent: Color(hex: 0x3A64C4),
        accent2: Color(hex: 0x23996A),
        alert: Color(hex: 0xC24B46),
        amber: Color(hex: 0xC88F28),
        solar: Color(hex: 0xC88F28),
        lights: Color(hex: 0xC88F28),
        battery: Color(hex: 0x23996A),
        cool: Color(hex: 0x3C8EC2),
        house: Color(hex: 0x4B78C4),
        export: Color(hex: 0x6E64B8),
        ev: Color(hex: 0xB05067),
        fillSolar: Color(hex: 0xC88F28),
        fillLights: Color(hex: 0xC88F28),
        fillBattery: Color(hex: 0x23996A),
        fillCool: Color(hex: 0x3C8EC2),
        fillHouse: Color(hex: 0x4B78C4),
        fillExport: Color(hex: 0x6E64B8),
        onAccent: .white,
        onAlert: .white,
        onLights: Color(hex: 0x050607),
        onSolar: Color(hex: 0x050607),
        onBattery: Color(hex: 0x050607),
        border: Color.white.opacity(0.065),
        dockBg: Color(hex: 0x0A0B0D).opacity(0.95),
        dockInk: Color(hex: 0xC5C8CE),
        dockInkMuted: Color(hex: 0x4E4D49)
    )

    static let dimHighContrast = WcTokens(
        isDark: true,
        isDim: true,
        highContrast: true,
        canvas: Color(hex: 0x050607),
        surface: Color(hex: 0x0C0E11),
        sunken: Color(hex: 0x13161B),
        ink: Color(hex: 0xDFDDD6),
        inkMuted: Color(hex: 0xA09E97),
        inkDim: Color(hex: 0x7F7D77),
        accent: Color(hex: 0x5E8EFF),
        accent2: Color(hex: 0x2CC489),
        alert: Color(hex: 0xE85E66),
        amber: Color(hex: 0xE5AE3C),
        solar: Color(hex: 0xE5AE3C),
        lights: Color(hex: 0xE5AE3C),
        battery: Color(hex: 0x2CC489),
        cool: Color(hex: 0x4AAAE3),
        house: Color(hex: 0x5E8EFF),
        export: Color(hex: 0x9286EE),
        ev: Color(hex: 0xE3708A),
        fillSolar: Color(hex: 0xE5AE3C),
        fillLights: Color(hex: 0xE5AE3C),
        fillBattery: Color(hex: 0x2CC489),
        fillCool: Color(hex: 0x4AAAE3),
        fillHouse: Color(hex: 0x5E8EFF),
        fillExport: Color(hex: 0x9286EE),
        onAccent: Color(hex: 0x050607),
        onAlert: Color(hex: 0x050607),
        onLights: Color(hex: 0x050607),
        onSolar: Color(hex: 0x050607),
        onBattery: Color(hex: 0x050607),
        border: Color.white.opacity(0.12),
        dockBg: Color(hex: 0x0A0B0D).opacity(0.96),
        dockInk: Color(hex: 0xDFDDD6),
        dockInkMuted: Color(hex: 0x7F7D77)
    )

    /// Resolves `auto` using Home Assistant's `sun.sun` elevation (`<= -12°` => Dim, `< -2°` => Dark, else Light),
    /// switching automatically to the WCAG AA high-contrast palette when `highContrast` is true.
    static func resolve(mode: ThemeMode, sunEntity: Entity?, systemScheme: ColorScheme = .dark, highContrast: Bool = false) -> WcTokens {
        switch mode {
        case .light: return highContrast ? .lightHighContrast : .light
        case .dark: return highContrast ? .darkHighContrast : .dark
        case .dim: return highContrast ? .dimHighContrast : .dim
        case .auto:
            if let sun = sunEntity {
                if let elev = sun.double("elevation") {
                    if elev <= -12.0 { return highContrast ? .dimHighContrast : .dim }
                    if elev < -2.0 { return highContrast ? .darkHighContrast : .dark }
                    return highContrast ? .lightHighContrast : .light
                }
                if sun.state == "below_horizon" { return highContrast ? .darkHighContrast : .dark }
                if sun.state == "above_horizon" { return highContrast ? .lightHighContrast : .light }
            }
            if systemScheme == .light { return highContrast ? .lightHighContrast : .light }
            return highContrast ? .darkHighContrast : .dark
        }
    }
}

private struct WcTokensKey: EnvironmentKey {
    static let defaultValue: WcTokens = .dark
}

extension EnvironmentValues {
    var wcTokens: WcTokens {
        get { self[WcTokensKey.self] }
        set { self[WcTokensKey.self] = newValue }
    }
}

extension Color {
    init(hex: UInt32, opacity: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: opacity)
    }
}

// MARK: - Montserrat Typography

enum WcFont {
    static func light(_ size: CGFloat) -> Font { .custom("Montserrat-Light", size: size) }
    static func regular(_ size: CGFloat) -> Font { .custom("Montserrat-Regular", size: size) }
    static func medium(_ size: CGFloat) -> Font { .custom("Montserrat-Medium", size: size) }
    static func semiBold(_ size: CGFloat) -> Font { .custom("Montserrat-SemiBold", size: size) }
    static func bold(_ size: CGFloat) -> Font { .custom("Montserrat-Bold", size: size) }

    static let headlineXl = light(44)
    static let headlineLg = regular(30)
    static let headlineSm = semiBold(21)
    static let title = semiBold(17)
    static let body = regular(15)
    static let bodyMedium = medium(15)
    static let bodySm = regular(13)
    static let bodySmSemi = semiBold(13)
    static let label = semiBold(11)
    static let micro = bold(9.5)
}

// MARK: - Tabs

enum ConsoleTab: String, CaseIterable, Identifiable, Codable, Hashable, Sendable {
    case overview = "Overview"
    case areas = "Areas"
    case lights = "Lights"
    case climate = "Climate"
    case covers = "Covers"
    case devices = "Devices"
    case cars = "Cars"
    case family = "Family"
    case network = "Network"
    case energy = "Energy"
    case weather = "Weather"
    case security = "Security"
    case flows = "Flows"
    case calendar = "Calendar"
    case media = "Media"

    var id: String { rawValue }

    var symbolName: String {
        switch self {
        case .overview: return "house.fill"
        case .areas: return "square.grid.2x2.fill"
        case .lights: return "lightbulb.fill"
        case .climate: return "snowflake"
        case .covers: return "blinds.horizontal.closed"
        case .devices: return "cpu.fill"
        case .cars: return "car.fill"
        case .family: return "person.2.fill"
        case .network: return "network"
        case .energy: return "bolt.fill"
        case .weather: return "cloud.sun.fill"
        case .security: return "shield.fill"
        case .flows: return "wand.and.stars"
        case .calendar: return "calendar"
        case .media: return "play.rectangle.on.rectangle.fill"
        }
    }

    var shortLabel: String {
        switch self {
        case .overview: return "Home"
        case .areas: return "Areas"
        case .lights: return "Lights"
        case .climate: return "Climate"
        case .covers: return "Covers"
        case .devices: return "Devices"
        case .cars: return "Cars"
        case .family: return "Family"
        case .network: return "Network"
        case .energy: return "Energy"
        case .weather: return "Weather"
        case .security: return "Security"
        case .flows: return "Flows"
        case .calendar: return "Calendar"
        case .media: return "Media"
        }
    }

    var isToolTab: Bool {
        switch self {
        case .devices, .network, .flows, .calendar: return true
        default: return false
        }
    }

    static let defaultOrder: [ConsoleTab] = [
        .overview, .areas, .lights, .climate, .covers, .devices,
        .cars, .family, .network,
        .energy, .weather, .security, .flows, .calendar, .media,
    ]

    static func normalizedOrder(_ saved: [String]) -> [ConsoleTab] {
        var result: [ConsoleTab] = []
        var seen = Set<ConsoleTab>()
        for raw in saved {
            if let tab = ConsoleTab(rawValue: raw), seen.insert(tab).inserted {
                result.append(tab)
            }
        }
        for tab in defaultOrder where seen.insert(tab).inserted {
            result.append(tab)
        }
        return result
    }
}

// MARK: - Haptics

@MainActor
enum Haptics {
    static func light() {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
    }

    static func medium() {
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
    }

    static func selection() {
        UISelectionFeedbackGenerator().selectionChanged()
    }

    static func success() {
        UINotificationFeedbackGenerator().notificationOccurred(.success)
    }

    static func warning() {
        UINotificationFeedbackGenerator().notificationOccurred(.warning)
    }
}
