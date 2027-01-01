import SwiftUI
import UIKit
import HouseCore

/// Top-level router switching between Setup Wizard, Sign-In, the adaptive 12-tab ConsoleShell,
/// modal feature sheets (Settings, Quick Search, Assistant, Intercom, Timers/Alarms), and Night Ambient Mode.
struct RootView: View {
    @Environment(AppState.self) private var app
    @Environment(\.colorScheme) private var systemScheme
    @Environment(\.colorSchemeContrast) private var colorSchemeContrast
    @Environment(\.accessibilityReduceMotion) private var osReduceMotion
    @State private var wakeBloomOrigin: CGPoint? = nil

    private var reduceMotion: Bool {
        MotionLevel.resolve(pref: app.config.motionLevel, osReduced: osReduceMotion) != .full
    }

    var body: some View {
        let motionLevel = MotionLevel.resolve(pref: app.config.motionLevel, osReduced: osReduceMotion)
        let tokens = app.resolvedTokens(
            systemScheme: systemScheme,
            increasedContrast: colorSchemeContrast == .increased
        )
        let sunEnt = app.haState.entities["sun.sun"]
        let litKelvins = app.haState.entities.values.compactMap { e -> Int? in
            (e.domain == "light" && e.isOn) ? e.int("color_temp_kelvin") : nil
        }
        let avgKelvin: Int? = litKelvins.isEmpty ? nil : (litKelvins.reduce(0, +) / litKelvins.count)
        let ambientOptics = AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg: sunEnt?.double("elevation") ?? 18.0,
            sunAzimuthDeg: sunEnt?.double("azimuth") ?? 315.0,
            avgRoomKelvin: avgKelvin,
            isDark: tokens.isDark,
            enabled: true,
            isStill: motionLevel == .still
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
        .environment(\.houseMotionLevel, motionLevel)
        .environment(\.ambientOptics, ambientOptics)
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
        .sheet(isPresented: Binding(
            get: { app.showCareLogSheet },
            set: { app.showCareLogSheet = $0 }
        )) {
            CareLogSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showWhoCanSeeMeSheet },
            set: { app.showWhoCanSeeMeSheet = $0 }
        )) {
            WhoCanSeeMeSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(isPresented: Binding(
            get: { app.showSeniorScheduleSheet },
            set: { app.showSeniorScheduleSheet = $0 }
        )) {
            SeniorScheduleSheet()
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .sheet(item: Binding(
            get: { app.explainEntityId.map { ExplainEntityTarget(id: $0) } },
            set: { if $0 == nil { app.explainEntityId = nil } }
        )) { item in
            WhyDidThisHappenSheet(entityId: item.id)
                .environment(app)
                .environment(\.wcTokens, tokens)
        }
        .confirmationDialog(
            "Recently Logged — Log Again?",
            isPresented: Binding(
                get: { app.pendingDoubleDoseBaton != nil },
                set: { if !$0 { app.pendingDoubleDoseBaton = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let pending = app.pendingDoubleDoseBaton {
                Button("Mark Done Again", role: .destructive) {
                    app.confirmDoubleDoseBaton(pending)
                }
            }
            Button("Cancel", role: .cancel) { app.pendingDoubleDoseBaton = nil }
        } message: {
            if let pending = app.pendingDoubleDoseBaton,
               let warn = HouseholdDFeatures.evaluateDoubleDose(baton: pending.baton) {
                Text("\(warn.itemTitle) was already logged by \(warn.lastActor) \(warn.minutesAgo) min ago.")
            }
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
            AmbientModeView { tapPoint in
                wakeBloomOrigin = tapPoint
                app.showAmbientMode = false
                app.resetAmbientIdleTimer()
            }
            .environment(app)
            .environment(\.wcTokens, tokens)
        }
        .overlay {
            TouchOriginWakeBloomView(origin: wakeBloomOrigin) {
                wakeBloomOrigin = nil
            }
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
                        VStack(spacing: 0) {
                            TabAttentionBannerView(
                                items: app.tabAttentionByTab[app.activeTab] ?? [],
                                onOpenTarget: { item in
                                    if let sub = item.targetSubView {
                                        switch sub {
                                        case SpaceMigration.subviewRooms, SpaceMigration.subviewLights, SpaceMigration.subviewCovers, SpaceMigration.subviewClimate:
                                            app.roomsSubView = sub
                                        case SpaceMigration.subviewFamily, SpaceMigration.subviewCalendar:
                                            app.familySubView = sub
                                        case SpaceMigration.subviewSecurity, SpaceMigration.subviewHomeToday, SpaceMigration.subviewNetwork:
                                            app.securitySubView = sub
                                        case SpaceMigration.subviewDevices, SpaceMigration.subviewMedia, SpaceMigration.subviewFlows:
                                            app.manageSubView = sub
                                        default: break
                                        }
                                    }
                                    if let aid = item.targetAreaId {
                                        app.focusedAreaId = aid
                                    }
                                    if let peer = item.targetChatPeerId {
                                        app.activeTab = .family
                                        app.familySubView = SpaceMigration.subviewFamily
                                        app.openFamilyChat(peerId: peer, focusMessageId: item.targetMessageId)
                                    }
                                },
                                onDismiss: { app.dismissAttention($0) },
                                currentSubView: {
                                    switch app.activeTab {
                                    case .areas: return app.roomsSubView
                                    case .family: return app.familySubView
                                    case .security: return app.securitySubView
                                    case .devices: return app.manageSubView
                                    default: return nil
                                    }
                                }()
                            )
                            Group {
                            switch app.activeTab {
                            case .overview:
                                OverviewTab()
                            case .areas:
                                SpaceSubContainer(
                                    options: [
                                        (SpaceMigration.subviewRooms, "Rooms"),
                                        (SpaceMigration.subviewLights, "Lights"),
                                        (SpaceMigration.subviewCovers, "Blinds"),
                                        (SpaceMigration.subviewClimate, "Climate"),
                                    ].filter { app.allowedSubViews.contains($0.0) },
                                    selection: Binding(get: { app.roomsSubView }, set: { app.roomsSubView = $0 })
                                ) { active in
                                    switch active {
                                    case SpaceMigration.subviewLights: LightsTab()
                                    case SpaceMigration.subviewCovers: CoversTab()
                                    case SpaceMigration.subviewClimate: ClimateTab()
                                    default: AreasTab()
                                    }
                                }
                            case .family:
                                SpaceSubContainer(
                                    options: [
                                        (SpaceMigration.subviewFamily, "Family"),
                                        (SpaceMigration.subviewCalendar, "Calendar"),
                                    ].filter { app.allowedSubViews.contains($0.0) },
                                    selection: Binding(get: { app.familySubView }, set: { app.familySubView = $0 })
                                ) { active in
                                    switch active {
                                    case SpaceMigration.subviewCalendar: CalendarTab()
                                    default: FamilyTab()
                                    }
                                }
                            case .security:
                                SpaceSubContainer(
                                    options: [
                                        (SpaceMigration.subviewSecurity, "Locks & Cams"),
                                        (SpaceMigration.subviewHomeToday, "Home Today"),
                                        (SpaceMigration.subviewNetwork, "Network"),
                                    ].filter { app.allowedSubViews.contains($0.0) },
                                    selection: Binding(get: { app.securitySubView }, set: { app.securitySubView = $0 })
                                ) { active in
                                    switch active {
                                    case SpaceMigration.subviewHomeToday: HomeTodaySecuritySubPane()
                                    case SpaceMigration.subviewNetwork: NetworkTab()
                                    default: SecurityTab()
                                    }
                                }
                            case .weather:
                                WeatherTab()
                            case .energy:
                                EnergyTab()
                            case .cars:
                                CarsTab()
                            case .devices:
                                SpaceSubContainer(
                                    options: [
                                        (SpaceMigration.subviewDevices, "Appliances"),
                                        (SpaceMigration.subviewMedia, "Media"),
                                        (SpaceMigration.subviewFlows, "Automations"),
                                    ].filter { app.allowedSubViews.contains($0.0) },
                                    selection: Binding(get: { app.manageSubView }, set: { app.manageSubView = $0 })
                                ) { active in
                                    switch active {
                                    case SpaceMigration.subviewMedia: MediaTab()
                                    case SpaceMigration.subviewFlows: FlowsTab()
                                    default: DevicesTab()
                                    }
                                }
                            }
                        }
                        }
                        .id("tab:\(app.activeTab.rawValue)")
                        .transition(HouseMotion.tabTransition(reduced: reduceMotion))
                    }
                }
                .animation(
                    motionLevel == .still
                        ? nil
                        : (app.focusedAreaId != nil
                            ? HouseMotion.easeSheet(duration: reduceMotion ? HouseMotion.micro : HouseMotion.base)
                            : HouseMotion.easeOut(duration: reduceMotion ? HouseMotion.micro : HouseMotion.base)),
                    value: app.focusedAreaId ?? "tab:\(app.activeTab.rawValue)"
                )
            }
        }
    }
}

private struct SpaceSubContainer<Content: View>: View {
    @Environment(\.wcTokens) private var t
    let options: [(String, String)]
    @Binding var selection: String
    @ViewBuilder let content: (String) -> Content

    var body: some View {
        let effective = options.first(where: { $0.0 == selection })?.0 ?? options.first?.0 ?? selection
        VStack(spacing: 0) {
            if options.count > 1 {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(options, id: \.0) { opt in
                            let sel = opt.0 == effective
                            Button {
                                Haptics.selection()
                                selection = opt.0
                            } label: {
                                Text(opt.1)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(sel ? Color.white : t.ink)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 8)
                                    .frame(minHeight: 40)
                                    .background(Capsule().fill(sel ? t.accent : t.sunken))
                                    .overlay(Capsule().strokeBorder(sel ? t.accent : t.border, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                }
            }
            content(effective)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }
}
