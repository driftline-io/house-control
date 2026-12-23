import SwiftUI
import UIKit
import HouseCore

/// Top-level router switching between Setup Wizard, Sign-In, the adaptive 12-tab ConsoleShell,
/// modal feature sheets (Settings, Quick Search, Assistant, Intercom, Timers/Alarms), and Night Ambient Mode.
struct RootView: View {
    @Environment(AppState.self) private var app
    @Environment(\.colorScheme) private var systemScheme
    @Environment(\.colorSchemeContrast) private var colorSchemeContrast
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let tokens = app.resolvedTokens(
            systemScheme: systemScheme,
            increasedContrast: colorSchemeContrast == .increased
        )

        Group {
            if !app.config.setupComplete || !app.config.hasHaUrl || app.showSetupWizard {
                SetupWizardView(
                    initialStep: app.setupInitialStep,
                    canCancel: app.config.setupComplete && app.config.hasHaUrl,
                    onCancel: { app.showSetupWizard = false }
                )
            } else if !app.signedIn {
                SignInView()
            } else if !app.haState.policyReady && !app.haState.isAdmin {
                ZStack {
                    tokens.canvas.ignoresSafeArea()
                    VStack(spacing: 14) {
                        ProgressView()
                            .controlSize(.large)
                            .tint(tokens.accent)
                        Text("Loading account permissions…")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(tokens.inkMuted)
                    }
                }
            } else if UserAccessControl.isExpiredPolicy(app.activeAccessPolicy) {
                ZStack {
                    tokens.canvas.ignoresSafeArea()
                    WcCard(padding: 24) {
                        VStack(spacing: 14) {
                            Image(systemName: "clock.badge.exclamationmark")
                                .font(.system(size: 36, weight: .semibold))
                                .foregroundStyle(tokens.alert)
                            Text("Guest Pass Expired")
                                .font(WcFont.headlineSm)
                                .foregroundStyle(tokens.ink)
                            Text("Your temporary house access has ended. Ask a household admin to extend it or sign out.")
                                .font(WcFont.bodySm)
                                .foregroundStyle(tokens.inkMuted)
                                .multilineTextAlignment(.center)
                            Button {
                                Task { await app.signOut() }
                            } label: {
                                Text("Sign Out")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 22)
                                    .padding(.vertical, 10)
                                    .background(Capsule().fill(tokens.accent))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(24)
                }
            } else {
                mainConsole
            }
        }
        .environment(\.wcTokens, tokens)
        .preferredColorScheme(app.themeMode == .auto ? nil : tokens.colorScheme)
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = app.keepScreenAwake
        }
        .sheet(isPresented: Binding(
            get: { app.showSettings },
            set: { app.showSettings = $0 }
        )) {
            SettingsView()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showQuickSearch },
            set: { app.showQuickSearch = $0 }
        )) {
            QuickSearchView()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showAssistant },
            set: { app.showAssistant = $0 }
        )) {
            AssistantSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showIntercom },
            set: { app.showIntercom = $0 }
        )) {
            IntercomSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showFamilyMessages },
            set: { app.showFamilyMessages = $0 }
        )) {
            FamilyMessagesSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showTimersAlarms },
            set: { app.showTimersAlarms = $0 }
        )) {
            TimersAlarmsSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showLivingModesHub },
            set: { app.showLivingModesHub = $0 }
        )) {
            LivingModesHubSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showBatonsSheet },
            set: { app.showBatonsSheet = $0 }
        )) {
            BatonManagerSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showPreFlightSheet },
            set: { app.showPreFlightSheet = $0 }
        )) {
            PreFlightLeavingSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showHomeSwitcher },
            set: { app.showHomeSwitcher = $0 }
        )) {
            HomeSwitcherSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showGuestWelcomePack },
            set: { app.showGuestWelcomePack = $0 }
        )) {
            GuestWelcomePackSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showDoorbellSettings },
            set: { app.showDoorbellSettings = $0 }
        )) {
            DoorbellConfigSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(item: Binding(
            get: { app.activeDoorbellCallCamera },
            set: { next in
                if next == nil { app.hangUpDoorbellCall() }
                else { app.activeDoorbellCallCamera = next }
            }
        )) { cam in
            FullscreenCameraSheet(
                camera: cam,
                isRinging: app.doorbellCallIsRinging,
                onHangUp: { app.hangUpDoorbellCall() }
            )
            .environment(app)
            .environment(\.wcTokens, tokens)
        }
        .fullScreenCover(isPresented: Binding(
            get: { app.showAmbientMode },
            set: { app.showAmbientMode = $0 }
        )) {
            AmbientModeView {
                app.showAmbientMode = false
                app.resetAmbientIdleTimer()
            }
            .environment(app)
            .environment(\.wcTokens, tokens)
        }
    }

    @ViewBuilder
    private var mainConsole: some View {
        let mode = app.effectiveUiMode
        if mode != AppConfig.uiModeStandard && app.focusedAreaId == nil {
            AdaptiveHomeView(mode: mode)
        } else {
            ConsoleShell {
                ZStack {
                    if let areaId = app.focusedAreaId {
                        AreaDetailView(areaId: areaId)
                            .id("area:\(areaId)")
                            .transition(HouseMotion.areaPushTransition(reduced: reduceMotion))
                    } else {
                        Group {
                            switch app.activeTab {
                            case .overview:
                                OverviewTab()
                            case .areas:
                                AreasTab()
                            case .lights:
                                LightsTab()
                            case .climate:
                                ClimateTab()
                            case .covers:
                                CoversTab()
                            case .devices:
                                DevicesTab()
                            case .cars:
                                CarsTab()
                            case .family:
                                FamilyTab()
                            case .network:
                                NetworkTab()
                            case .energy:
                                EnergyTab()
                            case .weather:
                                WeatherTab()
                            case .security:
                                SecurityTab()
                            case .flows:
                                FlowsTab()
                            case .calendar:
                                CalendarTab()
                            case .media:
                                MediaTab()
                            }
                        }
                        .id("tab:\(app.activeTab.rawValue)")
                        .transition(HouseMotion.tabTransition(reduced: reduceMotion))
                    }
                }
                .animation(
                    HouseMotion.easeOut(duration: reduceMotion ? HouseMotion.micro : HouseMotion.base),
                    value: app.focusedAreaId ?? "tab:\(app.activeTab.rawValue)"
                )
            }
        }
    }
}
