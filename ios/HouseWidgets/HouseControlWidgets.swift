import AppIntents
import SwiftUI
import WidgetKit

// MARK: - iOS 18 Control Center & Lock Screen Controls

@available(iOS 18.0, *)
struct AllLightsOffControlWidget: ControlWidget {
    static let kind = "com.houseconsole.control.allLightsOff"

    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: Self.kind) {
            ControlWidgetButton(action: AllLightsOffIntent()) {
                Label("All Lights Off", systemImage: "lightbulb.slash.fill")
            }
        }
        .displayName("All Lights Off")
        .description("Turn off all active lights in your home.")
    }
}

@available(iOS 18.0, *)
struct GoodnightControlWidget: ControlWidget {
    static let kind = "com.houseconsole.control.goodnight"

    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: Self.kind) {
            ControlWidgetButton(action: GoodnightRoutineIntent()) {
                Label("Goodnight", systemImage: "moon.stars.fill")
            }
        }
        .displayName("Goodnight Routine")
        .description("Lights off, blinds closed, and front door locked.")
    }
}
