import AppIntents
import Foundation
import WidgetKit
import HouseCore

// MARK: - Shared Executor Factory (Works in Main App & Widget/Control Extensions)

enum HouseIntentRuntime {
    static func makeExecutor() -> WidgetActionExecutor {
        let kv = UserDefaultsKeyValueStore(suiteName: HouseSharedGroup.suiteName)
        let configStore = AppConfigStore(store: kv)
        let secrets = KeychainSecretStore(accessGroup: HouseSharedGroup.keychainAccessGroup)
        let pinStore = TlsPinStore(store: SecretKeyValueStore(secrets: secrets, legacy: kv))
        let http = URLSessionHTTPTransport(tlsPinStore: pinStore)
        let auth = HaAuth(http: http, secrets: secrets, configStore: configStore)
        let endpoints = Endpoints(configStore: configStore, http: http)
        let snapshotStore = WidgetSnapshotStore(store: kv)
        return WidgetActionExecutor(
            http: http,
            auth: auth,
            endpoints: endpoints,
            configStore: configStore,
            snapshotStore: snapshotStore
        )
    }

    static func loadSnapshot() -> WidgetSnapshot {
        let kv = UserDefaultsKeyValueStore(suiteName: HouseSharedGroup.suiteName)
        return WidgetSnapshotStore(store: kv).load() ?? .placeholder
    }
}

// MARK: - Turn Off All Lights

struct AllLightsOffIntent: AppIntent {
    static let title: LocalizedStringResource = "Turn Off All Lights"
    static let description = IntentDescription("Turns off all active house lights via Home Assistant.")
    static let openAppWhenRun: Bool = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let executor = HouseIntentRuntime.makeExecutor()
        let count = try await executor.turnOffAllLights()
        WidgetCenter.shared.reloadAllTimelines()
        if count == 0 {
            return .result(dialog: "All house lights are already off.")
        }
        return .result(dialog: "Turned off \(count) \(count == 1 ? "light" : "lights").")
    }
}

// MARK: - Lock / Toggle Front Door

struct TogglePrimaryLockIntent: AppIntent {
    static let title: LocalizedStringResource = "Toggle Primary Door Lock"
    static let description = IntentDescription("Locks or unlocks your primary house entry lock.")
    static let openAppWhenRun: Bool = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    @Parameter(title: "Lock Only", default: false)
    var forceLock: Bool

    init() {
        self.forceLock = false
    }

    init(forceLock: Bool) {
        self.forceLock = forceLock
    }

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let executor = HouseIntentRuntime.makeExecutor()
        let locked = try await executor.togglePrimaryLock(forceLock: forceLock ? true : nil)
        WidgetCenter.shared.reloadAllTimelines()
        return .result(dialog: locked ? "Front door locked." : "Front door unlocked.")
    }
}

// MARK: - Goodnight Routine

struct GoodnightRoutineIntent: AppIntent {
    static let title: LocalizedStringResource = "Run Goodnight Routine"
    static let description = IntentDescription("Turns off all lights, closes open blinds, and locks the primary door.")
    static let openAppWhenRun: Bool = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let executor = HouseIntentRuntime.makeExecutor()
        try await executor.runGoodnight()
        WidgetCenter.shared.reloadAllTimelines()
        return .result(dialog: "Goodnight routine complete. Lights off, blinds closed, and door locked.")
    }
}

// MARK: - Leave Home Routine

struct LeaveHomeRoutineIntent: AppIntent {
    static let title: LocalizedStringResource = "Run Leave Home Routine"
    static let description = IntentDescription("Secures the house when leaving: lights off, blinds closed, and primary lock secured.")
    static let openAppWhenRun: Bool = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let executor = HouseIntentRuntime.makeExecutor()
        try await executor.runLeaveHome()
        WidgetCenter.shared.reloadAllTimelines()
        return .result(dialog: "Leave home routine complete.")
    }
}

// MARK: - Spoken House Status Summary (Siri)

struct HouseStatusSummaryIntent: AppIntent {
    static let title: LocalizedStringResource = "Check House Status"
    static let description = IntentDescription("Reports lights, indoor temperature, door lock, battery level, and any active alerts.")
    static let openAppWhenRun: Bool = false
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresAuthentication

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let snap = HouseIntentRuntime.loadSnapshot()
        return .result(dialog: IntentDialog(stringLiteral: snap.spokenSummary))
    }
}

// MARK: - Open Specific Screen in House Control

struct OpenHouseConsoleIntent: AppIntent {
    static let title: LocalizedStringResource = "Open House Control"
    static let description = IntentDescription("Opens House Control to a specific tab.")
    static let openAppWhenRun: Bool = true

    @Parameter(title: "Destination", default: "overview")
    var destination: String

    init() {
        self.destination = "overview"
    }

    init(destination: String) {
        self.destination = destination
    }

    func perform() async throws -> some IntentResult {
        let defaults = HouseSharedGroup.sharedDefaults()
        defaults.set(destination, forKey: "house_console.pending_route")
        return .result()
    }
}
