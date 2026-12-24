import SwiftUI
import HouseCore

@main
struct HouseWatchApp: App {
    @State private var model = WatchAppModel()

    var body: some Scene {
        WindowGroup {
            WatchRootView()
                .environment(model)
                .onOpenURL { url in
                    model.handleOpenURL(url)
                }
        }
    }
}

struct WatchRootView: View {
    @Environment(WatchAppModel.self) private var model

    var body: some View {
        @Bindable var bindableModel = model
        ZStack(alignment: .bottom) {
            if !model.signedIn || !model.config.hasHaUrl {
                NavigationStack {
                    WatchSetupView(isSignedIn: false)
                }
            } else {
                NavigationStack(path: $bindableModel.navPath) {
                    WatchHomeView()
                        .navigationDestination(for: WatchRoute.self) { route in
                            switch route {
                            case .rooms:
                                WatchRoomsView()
                            case .room(let areaId):
                                WatchRoomDetailView(areaId: areaId)
                            case .lightDimmer(let entityId):
                                WatchLightDimmerView(entityId: entityId)
                            case .climate:
                                WatchClimateListView()
                            case .climateDial(let entityId):
                                WatchClimateDialView(entityId: entityId)
                            case .ev:
                                WatchVehicleView()
                            case .energy:
                                WatchEnergyView()
                            case .security:
                                WatchSecurityView()
                            case .family:
                                WatchFamilyAssistView()
                            case .setup:
                                WatchSetupView(isSignedIn: true)
                            }
                        }
                }
            }

            if let toast = model.toastMessage {
                Text(toast)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.white)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Capsule().fill(Color(white: 0.16).opacity(0.95)))
                    .padding(.bottom, 6)
                    .transition(.opacity.combined(with: .scale(scale: 0.92)))
            }
        }
        .background(Color.black.ignoresSafeArea())
        .animation(.spring(response: 0.28, dampingFraction: 0.85), value: model.toastMessage)
        .preferredColorScheme(.dark)
    }
}
