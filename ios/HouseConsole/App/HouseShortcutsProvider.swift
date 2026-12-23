import AppIntents

/// Exposes native Siri phrases and Shortcuts Spotlight entries for House Console.
struct HouseShortcutsProvider: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: AllLightsOffIntent(),
            phrases: [
                "Turn off all lights in \(.applicationName)",
                "All lights off in \(.applicationName)",
            ],
            shortTitle: "All Lights Off",
            systemImageName: "lightbulb.slash.fill"
        )
        AppShortcut(
            intent: GoodnightRoutineIntent(),
            phrases: [
                "Run goodnight in \(.applicationName)",
                "Goodnight \(.applicationName)",
            ],
            shortTitle: "Goodnight Routine",
            systemImageName: "moon.stars.fill"
        )
        AppShortcut(
            intent: LeaveHomeRoutineIntent(),
            phrases: [
                "Leave home in \(.applicationName)",
                "Secure the house in \(.applicationName)",
            ],
            shortTitle: "Leave Home",
            systemImageName: "figure.walk.departure"
        )
        AppShortcut(
            intent: TogglePrimaryLockIntent(forceLock: true),
            phrases: [
                "Lock the front door in \(.applicationName)",
                "Lock up with \(.applicationName)",
            ],
            shortTitle: "Lock Front Door",
            systemImageName: "lock.fill"
        )
        AppShortcut(
            intent: HouseStatusSummaryIntent(),
            phrases: [
                "How is the house in \(.applicationName)",
                "Check house status in \(.applicationName)",
            ],
            shortTitle: "House Status",
            systemImageName: "house.fill"
        )
    }
}
