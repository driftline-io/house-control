import SwiftUI
import HouseCore

@main
struct HouseConsoleApp: App {
    @State private var appState: AppState
    @Environment(\.scenePhase) private var scenePhase

    init() {
        let state = AppState()
        _appState = State(initialValue: state)
        AppState.shared = state
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(appState)
                .onAppear {
                    AppState.shared = appState
                    CrashTelemetryManager.shared.start(appState: appState)
                }
                .onOpenURL { url in
                    Task { await appState.handleDeepLink(url) }
                }
                .onChange(of: scenePhase) { _, phase in
                    switch phase {
                    case .active:
                        CrashTelemetryManager.shared.handleScenePhaseChange("active")
                        appState.resumeBackgroundPolls()
                        appState.consumePendingIntentRoute()
                        Task { await appState.ha.refreshLabelsIfNonAdmin() }
                    case .background:
                        CrashTelemetryManager.shared.handleScenePhaseChange("background")
                        appState.pauseBackgroundPolls()
                        CameraStreamPool.shared.releaseAllDetached()
                        appState.syncWidgetSnapshot(forceReload: true)
                    default:
                        break
                    }
                }
        }
    }
}
