import SwiftUI
import UIKit
import HouseCore

/// Settings sheet covering Appearance, Menu Order, Connection & Home, Shared Config Sync, JSON editor, and Sign Out.
struct SettingsView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var showMenuOrderSheet = false
    @State private var showOverviewOrderSheet = false
    @State private var showEntityEditorSheet = false
    @State private var showAccessSheet = false
    @State private var showChoreoLivingSheet = false
    @State private var showAlertCallsSheet = false
    @State private var showQrPairingSheet = false
    @State private var showMagicPassSheet = false
    @State private var showMemorySheet = false
    @State private var showJsonSheet = false
    @State private var showSignOutConfirm = false
    @State private var searchQuery = ""
    @State private var activeCategory = "hub"
    @State private var otaDraft = ""
    @State private var jsonDraft = ""
    @State private var jsonError: String?
    @State private var syncStatus: String?
    @State private var syncing = false
    @State private var telemetryEndpointDraft = ""
    @State private var telemetryStatus: String?
    @State private var frigateUrlDraft = ""

    private var searchTokens: [String] {
        searchQuery
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .split(whereSeparator: \.isWhitespace)
            .map(String.init)
    }

    private func showCatItem(_ cat: String, _ keywords: String) -> Bool {
        if !searchTokens.isEmpty {
            let hay = "\(cat) \(keywords)".lowercased()
            return searchTokens.allSatisfy { hay.contains($0) }
        }
        return activeCategory == "all" || activeCategory == cat
    }

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 14) {
                        searchAndCategoriesCard
                        if showCatItem("appearance", "theme light dark auto dim living modes") {
                            appearanceSection
                        }
                        if showCatItem("appearance", "units metric imperial fahrenheit celsius clock 12h 24h language english region") && !app.forcedKidMode {
                            unitsAndRegionSection
                        }
                        if showCatItem("kiosk", "ambient wall awake sleep night movie dim whisper") {
                            ambientAndWallSection
                        }
                        if showCatItem("intercom", "doorbell video intercom camera quick replies talk frigate nvr") && !app.isRestrictedSession && !app.forcedKidMode {
                            doorbellIntercomSection
                        }
                        if showCatItem("ai", "home assistant brain dual mode sync promises thermostats") && !app.isRestrictedSession && !app.forcedKidMode {
                            haBrainSection
                        }
                        if showCatItem("ai", "choreography movie dim focus fridge todo") && !app.isRestrictedSession && !app.forcedKidMode && app.haState.isAdmin {
                            choreographyLivingCard
                        }
                        if showCatItem("appearance", "navigation overview menu layout device motion") {
                            navigationSection
                        }
                        if showCatItem("rooms", "connection home server 3d ota update url") {
                            connectionSection
                        }
                        if showCatItem("household", "user access permissions child kid guest account") && app.haState.isAdmin && !app.forcedKidMode {
                            userAccessCard
                        }
                        if showCatItem("household", "apple watch companion sync complications") && app.watchBridge.isSupported && !app.isRestrictedSession && !app.forcedKidMode {
                            appleWatchSection
                        }
                        if showCatItem("advanced", "household config sync entities auto detect json redact privacy") {
                            sharedConfigSection
                        }
                        if showCatItem("household", "account sign out version build") {
                            accountSection
                        }
                        if showCatItem("advanced", "crash telemetry diagnostics logs sentry webhook support bundle bug redact hardware ids mac") && app.haState.isAdmin && !app.isRestrictedSession && !app.forcedKidMode {
                            diagnosticsAndTelemetrySection
                        }
                    }
                    .padding(16)
                    .frame(maxWidth: 720)
                    .frame(maxWidth: .infinity)
                }
            }
            .onAppear {
                otaDraft = app.config.otaUrl
                telemetryEndpointDraft = app.config.crashTelemetryEndpoint
                frigateUrlDraft = app.config.entities.frigateUrl
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                        .font(WcFont.bodySmSemi)
                }
            }
        }
        .sheet(isPresented: $showMenuOrderSheet) { MenuOrderSheet().environment(app).environment(\.wcTokens, t) }
        .sheet(isPresented: $showOverviewOrderSheet) { OverviewCustomizeSheet().environment(app).environment(\.wcTokens, t) }
        .sheet(isPresented: $showEntityEditorSheet) { EntityConfigEditorSheet { jsonDraft = app.configStore.exportJson(); jsonError = nil; showJsonSheet = true }.environment(app).environment(\.wcTokens, t) }
        .sheet(isPresented: $showAccessSheet) { UserAccessSettingsSheet().environment(app).environment(\.wcTokens, t) }
        .sheet(isPresented: $showChoreoLivingSheet) { ChoreographyLivingEditorSheet().environment(app).environment(\.wcTokens, t) }
        .sheet(isPresented: Binding(get: { app.showHandoverSheet }, set: { app.showHandoverSheet = $0 })) { HandoverPacketSheet().environment(app).environment(\.wcTokens, t) }
        .sheet(isPresented: Binding(get: { app.showTlsPinSheet }, set: { app.showTlsPinSheet = $0 })) { TlsPinInspectorSheet().environment(app).environment(\.wcTokens, t) }
        .sheet(isPresented: $showJsonSheet) { jsonConfigSheet }
        .sheet(isPresented: $showAlertCallsSheet) { AlertCallsSettingsSheet().environment(app).environment(\.wcTokens, t) }
        .sheet(isPresented: $showQrPairingSheet) { QrDevicePairingSheet().environment(app).environment(\.wcTokens, t) }
        .sheet(isPresented: $showMagicPassSheet) { MagicPassIssuerSheet().environment(app).environment(\.wcTokens, t) }
        .sheet(isPresented: $showMemorySheet) { HouseMemoryAndDossierSheet().environment(app).environment(\.wcTokens, t) }
        .confirmationDialog("Sign out of Home Assistant?", isPresented: $showSignOutConfirm, titleVisibility: .visible) {
            Button("Sign Out", role: .destructive) {
                Task { await app.signOut() }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Your server URLs stay saved, and your credentials will be removed from Keychain.")
        }
    }

    // MARK: - Search & Categorized Hub

    private var searchAndCategoriesCard: some View {
        WcCard(padding: 14) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(t.inkMuted)
                    TextField("Search settings (theme, 3D, entities, watch, access…)", text: $searchQuery)
                        .textFieldStyle(.plain)
                    if !searchQuery.isEmpty {
                        Button("Clear") { searchQuery = "" }
                            .font(WcFont.micro)
                            .foregroundStyle(t.accent)
                    }
                }
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))

                if searchTokens.isEmpty {
                    if activeCategory != "hub" {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach([
                                    ("hub", "Categories", "square.grid.2x2"),
                                    ("appearance", "Appearance", "paintbrush.fill"),
                                    ("intercom", "Intercom", "video.doorbell.fill"),
                                    ("rooms", "Rooms & Sync", "house.fill"),
                                    ("ai", "AI & Scenes", "sparkles"),
                                    ("household", "Household", "person.2.fill"),
                                    ("kiosk", "Wall & Ambient", "moon.stars.fill"),
                                    ("advanced", "Advanced", "wrench.and.screwdriver.fill"),
                                    ("all", "Show All", "list.bullet"),
                                ], id: \.0) { catId, label, sym in
                                    WcChip(label, symbol: sym, active: activeCategory == catId) {
                                        activeCategory = catId
                                    }
                                }
                            }
                        }
                    }

                    if activeCategory == "hub" {
                        ForEach([
                            ("appearance", "Appearance & Layout", "Theme, Motion Level, Scheduled Dim, Living Modes & Menu", "paintbrush.fill"),
                            ("intercom", "Doorbell, Intercom & Quiet Hours", "Doorbell Camera, Live Talk, Replies & Frigate NVR", "video.doorbell.fill"),
                            ("rooms", "Rooms, Entities & Sync", "Connection, Configure Entities & OTA", "house.fill"),
                            ("ai", "Scenes, Choreography & Fridge", "Movie Night Dim, TV PiP, Focus Call & Shopping Todo", "sparkles"),
                            ("household", "Household, Kids & Access", "User Permissions, Watch Companion & Account", "person.2.fill"),
                            ("kiosk", "Wall Display & Ambient", "Screen Awake, Night Ambient Clock & Quiet Mode", "moon.stars.fill"),
                            ("advanced", "Advanced, Privacy & Diagnostics", "Hide Hardware IDs, Config JSON & Telemetry Logs", "wrench.and.screwdriver.fill"),
                        ], id: \.0) { catId, title, sub, sym in
                            Button {
                                Haptics.selection()
                                activeCategory = catId
                            } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: sym)
                                        .font(.system(size: 16, weight: .semibold))
                                        .foregroundStyle(t.accent)
                                        .frame(width: 26)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(title).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                        Text(sub).font(WcFont.micro).foregroundStyle(t.inkMuted).lineLimit(2)
                                    }
                                    Spacer()
                                    Image(systemName: "chevron.right").font(.system(size: 12, weight: .semibold)).foregroundStyle(t.inkDim)
                                }
                                .padding(11)
                                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }

    private var choreographyLivingCard: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Choreography & Scene Entities", subtitle: "Movie dim player, TV PiP camera, Focus Call & Kitchen shopping list")
                WcChip("Configure Choreography & Fridge", symbol: "film.fill", active: true) {
                    showChoreoLivingSheet = true
                }
            }
        }
    }

    private var userAccessCard: some View {
        let count = app.config.entities.userAccessPolicies.filter(\.enabled).count
        return WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader(
                    "User Access Control",
                    subtitle: count == 0 ? "No per-user room or tab limits configured" : "\(count) active user access rule\(count == 1 ? "" : "s")"
                )
                WcChip("Manage User Permissions", symbol: "person.badge.shield.checkmark.fill", active: count > 0) {
                    showAccessSheet = true
                }
            }
        }
    }

    // MARK: - Appearance

    private var appearanceSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Appearance", subtitle: "Auto follows sun.sun elevation")
                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach(ThemeMode.allCases) { mode in
                        WcChip(
                            mode.label,
                            symbol: mode.symbolName,
                            active: app.themeMode == mode
                        ) {
                            app.themeMode = mode
                        }
                    }
                    if !app.forcedKidMode {
                        WcChip(
                            "Household & Living Modes",
                            symbol: "house.and.flag.fill",
                            active: app.config.uiMode != AppConfig.uiModeStandard
                        ) {
                            dismiss()
                            app.showLivingModesHub = true
                        }
                    }
                }
                Divider().overlay(t.border)
                VStack(alignment: .leading, spacing: 6) {
                    Text("PALETTE CONTRAST")
                        .font(WcFont.micro)
                        .foregroundStyle(t.inkDim)
                    Text("Uses Luminous Stone by default and switches to WCAG AA high contrast when Increase Contrast is enabled.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        ForEach([
                            (AppConfig.contrastAuto, "Auto (OS)"),
                            (AppConfig.contrastStandard, "Standard"),
                            (AppConfig.contrastHigh, "High Contrast"),
                        ], id: \.0) { id, label in
                            WcChip(label, symbol: "circle.lefthalf.filled", active: app.config.highContrastMode == id) {
                                app.configStore.update { $0.highContrastMode = id }
                            }
                        }
                    }
                }
                Divider().overlay(t.border)
                VStack(alignment: .leading, spacing: 6) {
                    Text("MOTION LEVEL")
                        .font(WcFont.micro)
                        .foregroundStyle(t.inkDim)
                    Text("Still freezes ambient starfields, energy particles, and UI transitions completely.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        ForEach([
                            ("full", "Full"),
                            ("reduced", "Reduced"),
                            ("still", "Still"),
                        ], id: \.0) { id, label in
                            WcChip(label, symbol: id == "still" ? "pause.circle" : "sparkles", active: app.config.motionLevel == id) {
                                app.setMotionLevel(id)
                            }
                        }
                    }
                }
                Divider().overlay(t.border)
                LiveReadabilityPreviewCard()
                Divider().overlay(t.border)
                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    WcChip("Handover Sheet", symbol: "doc.richtext.fill") {
                        app.showHandoverSheet = true
                    }
                    if app.haState.isAdmin {
                        WcChip("TLS Cert Pins", symbol: "lock.shield.fill") {
                            app.showTlsPinSheet = true
                        }
                    }
                }
                Divider().overlay(t.border)
                Toggle(isOn: Binding(
                    get: { app.config.dimScheduleEnabled },
                    set: { on in
                        app.configStore.update { $0.dimScheduleEnabled = on }
                        app.config = app.configStore.current
                    }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Scheduled Night Dim").font(WcFont.bodyMedium).foregroundStyle(t.ink)
                        Text("Switch to ultra-low OLED Dim palette between selected hours")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                }
                .tint(t.accent)
                if app.config.dimScheduleEnabled {
                    HStack(spacing: 12) {
                        Stepper("Start: \(app.config.dimStartHour):00", value: Binding(
                            get: { app.config.dimStartHour },
                            set: { h in app.configStore.update { $0.dimStartHour = h }; app.config = app.configStore.current }
                        ), in: 0...23)
                        .font(WcFont.bodySm)
                        Stepper("End: \(app.config.dimEndHour):00", value: Binding(
                            get: { app.config.dimEndHour },
                            set: { h in app.configStore.update { $0.dimEndHour = h }; app.config = app.configStore.current }
                        ), in: 0...23)
                        .font(WcFont.bodySm)
                    }
                }
                if app.themeMode == .auto {
                    Toggle(isOn: Binding(
                        get: { app.config.themeScheduleEnabled },
                        set: { on in
                            app.configStore.update { $0.themeScheduleEnabled = on }
                            app.config = app.configStore.current
                        }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Scheduled Light / Dark").font(WcFont.bodyMedium).foregroundStyle(t.ink)
                            Text("Override sun elevation with fixed Dark and Light hours")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    .tint(t.accent)
                    if app.config.themeScheduleEnabled {
                        HStack(spacing: 12) {
                            Stepper("Dark: \(app.config.darkStartHour):00", value: Binding(
                                get: { app.config.darkStartHour },
                                set: { h in app.configStore.update { $0.darkStartHour = h }; app.config = app.configStore.current }
                            ), in: 0...23)
                            .font(WcFont.bodySm)
                            Stepper("Light: \(app.config.lightStartHour):00", value: Binding(
                                get: { app.config.lightStartHour },
                                set: { h in app.configStore.update { $0.lightStartHour = h }; app.config = app.configStore.current }
                            ), in: 0...23)
                            .font(WcFont.bodySm)
                        }
                    }
                }
            }
        }
    }

    // MARK: - Ambient & Wall Display

    private var ambientAndWallSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Ambient & Wall Mode", subtitle: "Ideal for mounted iPads & bedside stands")

                Toggle(isOn: Binding(
                    get: { app.keepScreenAwake },
                    set: { app.keepScreenAwake = $0 }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Keep Screen Awake")
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                        Text("Prevents iOS auto-lock while House Control is open")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                }
                .tint(t.accent)

                Divider().overlay(t.border)

                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Auto Night Ambient")
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                        Text("Enter OLED night-sky clock after inactivity")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                    Spacer()
                    Picker("Idle timeout", selection: Binding(
                        get: { app.ambientIdleMinutes },
                        set: { app.ambientIdleMinutes = $0 }
                    )) {
                        Text("Off").tag(0)
                        Text("5 min").tag(5)
                        Text("10 min").tag(10)
                        Text("15 min").tag(15)
                        Text("30 min").tag(30)
                    }
                    .labelsHidden()
                }

                WcChip("Preview Night Ambient Mode", symbol: "moon.stars.fill", active: true, activeColor: Color(hex: 0x312E81)) {
                    dismiss()
                    app.showAmbientMode = true
                }

                if !app.forcedKidMode && app.activeAccessPolicy == nil {
                    Divider().overlay(t.border)

                    Toggle(isOn: Binding(
                        get: { app.config.entities.choreography.movieDimEnabled },
                        set: { app.setChoreographyFlags(movieDim: $0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Movie Dim & Pathway Glow")
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            Text("Dim room lights after dusk on playback; glow hallway on pause")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    .tint(t.accent)

                    Toggle(isOn: Binding(
                        get: { app.config.entities.whisperNightMode },
                        set: { app.setChoreographyFlags(whisperNight: $0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Whisper-Aware Night Mode")
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            Text("Quiet speaker confirmations late at night or during Nap Mode")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    .tint(t.accent)
                }
            }
        }
    }

    // MARK: - Doorbell & Video Intercom

    private var doorbellIntercomSection: some View {
        let ec = app.config.entities
        let resolvedCam = EntityResolver.doorbellCamera(config: app.config, entities: app.haState.entities)
        return WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader(
                    "Doorbell & Video Intercom",
                    subtitle: resolvedCam.map { "Camera: \($0.name)" } ?? "Configure a doorbell camera to enable live call popups"
                )

                Toggle(isOn: Binding(
                    get: { ec.doorbellPopupEnabled },
                    set: { on in app.configStore.update { $0.entities.doorbellPopupEnabled = on } }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Show live video on doorbell ring")
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                        Text("Pop up the live doorbell call view with Talk, Quick Replies, Unlock, and Hang Up")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                }
                .tint(t.accent)

                if ec.doorbellPopupEnabled {
                    Divider().overlay(t.border)

                    Toggle(isOn: Binding(
                        get: { ec.doorbellPopupOnPhones },
                        set: { on in app.configStore.update { $0.entities.doorbellPopupOnPhones = on } }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Also show on iPhone")
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            Text("Auto-open on iPhones as well as wall-mounted iPads while open")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    .tint(t.accent)

                    Toggle(isOn: Binding(
                        get: { ec.doorbellTwoWayTalk },
                        set: { on in app.configStore.update { $0.entities.doorbellTwoWayTalk = on } }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Live two-way talk (WebRTC)")
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            Text("Talk live through compatible doorbells; falls back to speaker voice reply")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    .tint(t.accent)

                    Toggle(isOn: Binding(
                        get: { ec.doorbellAutoUnmuteOnAnswer },
                        set: { on in app.configStore.update { $0.entities.doorbellAutoUnmuteOnAnswer = on } }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Auto-unmute when answering")
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            Text("Turn on visitor audio as soon as you tap Answer or Talk")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    .tint(t.accent)

                    Toggle(isOn: Binding(
                        get: { ec.doorbellRingSound },
                        set: { on in app.configStore.update { $0.entities.doorbellRingSound = on } }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Play chime alert on ring")
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            Text("Silenced automatically during Whisper Night & Nap mode")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    .tint(t.accent)

                    Text("AUTO-DISMISS IF UNANSWERED")
                        .font(WcFont.micro)
                        .tracking(0.8)
                        .foregroundStyle(t.inkMuted)

                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        ForEach([(30, "30s"), (60, "60s"), (120, "2 min"), (0, "Never")], id: \.0) { secs, lbl in
                            WcChip(lbl, symbol: "timer", active: ec.doorbellAutoDismissSec == secs) {
                                app.configStore.update { $0.entities.doorbellAutoDismissSec = secs }
                            }
                        }
                    }
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    WcChip("Camera, Sensor & Replies", symbol: "video.doorbell.fill") {
                        dismiss()
                        app.showDoorbellSettings = true
                    }
                    if resolvedCam != nil {
                        WcChip("Test Doorbell Call", symbol: "phone.badge.waveform.fill", active: true, activeColor: t.accent2) {
                            app.triggerTestDoorbellCall()
                        }
                    }
                }

                if app.haState.isAdmin {
                    Divider().overlay(t.border)
                    VStack(alignment: .leading, spacing: 6) {
                        Text("FRIGATE / NVR BASE URL (OPTIONAL)")
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkDim)
                        HStack(spacing: 8) {
                            TextField("http://192.168.x.x:5000 or https://...", text: $frigateUrlDraft)
                                .textFieldStyle(.roundedBorder)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                            WcChip("Save", active: frigateUrlDraft != app.config.entities.frigateUrl) {
                                let norm = AppConfig.normalizeUrl(frigateUrlDraft, defaultHttps: false)
                                let safe = (norm.lowercased().hasPrefix("https://") || Endpoints.isLocalAddress(norm)) ? norm : ""
                                frigateUrlDraft = safe
                                app.updateEntityConfig { $0.frigateUrl = safe }
                                syncStatus = safe.isEmpty ? "Cleared Frigate URL." : "Saved Frigate NVR URL."
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Navigation & Layout

    private var navigationSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Navigation & Device")

                Button {
                    Haptics.light()
                    showOverviewOrderSheet = true
                } label: {
                    HStack {
                        Image(systemName: "slider.horizontal.3")
                            .font(.system(size: 18))
                            .foregroundStyle(t.accent)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Customize Overview Cards")
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            Text("Drag to reorder or hide Overview cards on this device")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(t.inkDim)
                    }
                }
                .buttonStyle(.plain)

                Divider().overlay(t.border)

                Button {
                    Haptics.light()
                    showMenuOrderSheet = true
                } label: {
                    HStack {
                        Image(systemName: "line.3.horizontal.decrease.circle.fill")
                            .font(.system(size: 18))
                            .foregroundStyle(t.accent)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Customize Menu Order")
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            Text("Reorder the \(ConsoleTab.allCases.count) spaces in the left rail and drawer")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(t.inkDim)
                    }
                }
                .buttonStyle(.plain)

                if !app.isRestrictedSession && !app.forcedKidMode {
                    Divider().overlay(t.border)
                    Button {
                        Haptics.light()
                        dismiss()
                        app.openBrainLog()
                    } label: {
                        HStack {
                            Image(systemName: "brain.head.profile")
                                .font(.system(size: 18))
                                .foregroundStyle(Color(hex: 0x6366F1))
                            VStack(alignment: .leading, spacing: 2) {
                                Text("House Brain Activity Log")
                                    .font(WcFont.bodyMedium)
                                    .foregroundStyle(t.ink)
                                Text(app.brainStatusSummary)
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.inkMuted)
                            }
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(t.inkDim)
                        }
                    }
                    .buttonStyle(.plain)
                }

            }
        }
    }

    // MARK: - Connection & Home

    private var connectionSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Connection & Home") {
                    StatusBadge(
                        text: app.haState.link.rawValue.uppercased(),
                        color: app.haState.link == .online ? t.accent2 : (app.haState.link == .connecting ? t.amber : t.alert)
                    )
                }

                infoRow("Home", value: app.homeName)
                if !app.activeEndpointLabel.isEmpty {
                    infoRow("Active URL", value: app.activeEndpointLabel)
                }
                if let user = app.haState.currentUser {
                    infoRow("User", value: user.isAdmin ? "\(user.name) (Admin)" : user.name)
                }
                infoRow("Entities", value: "\(app.haState.entities.count) total · \(app.haState.areas.count) areas")

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    WcChip("Reconnect", symbol: "arrow.clockwise") {
                        Task {
                            await app.endpoints.reset()
                            await app.ha.reconnect()
                            app.showToast("Reconnecting to Home Assistant…")
                        }
                    }
                    if app.haState.isAdmin {
                        WcChip("Setup Wizard", symbol: "slider.horizontal.3") { app.openSetup(step: 0) }
                        WcChip("QR Pairing", symbol: "qrcode") { showQrPairingSheet = true }
                        WcChip("Magic Pass", symbol: "key.fill") { showMagicPassSheet = true }
                    }
                    WcChip("Alert Calls", symbol: "bell.badge") { showAlertCallsSheet = true }
                    WcChip("House Memory", symbol: "clock.arrow.circlepath") { showMemorySheet = true }
                }
                .padding(.top, 4)
            }
        }
    }

    // MARK: - Apple Watch Companion

    private var appleWatchSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Apple Watch", subtitle: "Auto-syncs Home Assistant sign-in & live complications")

                let statusLine: String = {
                    if !app.watchBridge.isPaired {
                        return "No Apple Watch paired with this iPhone."
                    }
                    if !app.watchBridge.isWatchAppInstalled {
                        return "Apple Watch paired — install House Control in the Watch app to enable wrist controls."
                    }
                    return app.watchBridge.isReachable
                        ? "Apple Watch connected · connects directly to HA over Wi-Fi/LTE once synced."
                        : "Apple Watch paired · syncs automatically when awake."
                }()

                Text(statusLine)
                    .font(WcFont.bodySm)
                    .foregroundStyle(t.inkMuted)

                if let msg = app.watchBridge.lastStatus {
                    Text(msg)
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.accent)
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    WcChip("Sync to Apple Watch", symbol: "applewatch.radiowaves.left.and.right") {
                        Task {
                            await app.syncToAppleWatch(force: true)
                            Haptics.success()
                        }
                    }
                }
            }
        }
    }

    // MARK: - Home Assistant Brain

    private var haBrainSection: some View {
        let brainActive = app.useHaBrain
        return WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader(
                    "Home Assistant Brain Sync",
                    subtitle: brainActive
                        ? "Active · Promises, Thermostat Guard & Batons run on HA"
                        : (app.haState.haBrainActive
                            ? "Detected in HA · Using on-device fallback"
                            : "Optional HA integration not detected · Using on-device brain")
                )
                Toggle(isOn: Binding(
                    get: { app.config.preferHaBrain },
                    set: { app.setPreferHaBrain($0) }
                )) {
                    Text("Prefer Home Assistant Brain")
                        .font(WcFont.body)
                        .foregroundStyle(t.ink)
                }
                .disabled(!app.haState.haBrainActive)
                .tint(t.accent)
            }
        }
    }

    // MARK: - Household Shared Config

    private var sharedConfigSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Household Configuration", subtitle: "Synced via Home Assistant shared storage")

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    WcChip(syncing ? "Syncing…" : "Pull from HA", symbol: "icloud.and.arrow.down") {
                        Task { await pullConfig() }
                    }
                    if app.haState.isAdmin {
                        WcChip("Push to HA", symbol: "icloud.and.arrow.up") {
                            Task { await pushConfig() }
                        }
                        WcChip("Configure Entities", symbol: "slider.horizontal.3", active: true) {
                            showEntityEditorSheet = true
                        }
                        WcChip("Auto-Detect Entities", symbol: "sparkles") {
                            let count = app.runAutoDetect()
                            syncStatus = count > 0
                                ? "Auto-detected \(count) new entity mappings."
                                : "All detectable entities are already configured."
                        }
                        if searchTokens.contains(where: { $0.contains("json") || $0.contains("advanced") }) {
                            WcChip("JSON Config", symbol: "curlybraces") {
                                jsonDraft = app.configStore.exportJson()
                                jsonError = nil
                                showJsonSheet = true
                            }
                        }
                    }
                }

                if app.haState.isAdmin {
                    Divider().overlay(t.border)
                    VStack(alignment: .leading, spacing: 6) {
                        Text("CUSTOM UPDATE FEED (OTA URL)")
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkDim)
                        HStack(spacing: 8) {
                            TextField("Optional OTA feed URL", text: $otaDraft)
                                .textFieldStyle(.roundedBorder)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                            WcChip("Save", active: otaDraft != app.config.otaUrl) {
                                app.setOtaUrl(otaDraft)
                                syncStatus = "Saved OTA feed URL."
                            }
                        }
                    }
                }

                if let syncStatus {
                    Text(syncStatus)
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                        .padding(.top, 2)
                }
            }
        }
    }

    // MARK: - Units, Clock & Region

    private var unitsAndRegionSection: some View {
        let uPrefs = app.unitPrefs
        return WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader(
                    "Units, Clock & Region",
                    subtitle: "\(uPrefs.tempUnit) · \(uPrefs.distanceUnit) · \(uPrefs.windUnit) · \(uPrefs.pressureUnit) · \(uPrefs.use12HourClock ? "12-hour" : "24-hour")"
                )

                Text("MEASUREMENT SYSTEM")
                    .font(WcFont.micro)
                    .tracking(0.8)
                    .foregroundStyle(t.inkDim)
                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach([
                        (ResolvedUnitPrefs.prefAuto, "Auto (HA)"),
                        (ResolvedUnitPrefs.prefMetric, "Metric (°C, km)"),
                        (ResolvedUnitPrefs.prefImperial, "US / Imperial (°F, mi)"),
                    ], id: \.0) { key, label in
                        WcChip(label, symbol: "ruler", active: app.config.unitSystemPref == key) {
                            app.configStore.update { $0.unitSystemPref = key }
                            app.config = app.configStore.current
                        }
                    }
                }

                Text("CLOCK FORMAT")
                    .font(WcFont.micro)
                    .tracking(0.8)
                    .foregroundStyle(t.inkDim)
                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach([
                        (ResolvedUnitPrefs.clockAuto, "Auto"),
                        (ResolvedUnitPrefs.clock12h, "12-hour (AM/PM)"),
                        (ResolvedUnitPrefs.clock24h, "24-hour"),
                    ], id: \.0) { key, label in
                        WcChip(label, symbol: "clock", active: app.config.clockFormatPref == key) {
                            app.configStore.update { $0.clockFormatPref = key }
                            app.config = app.configStore.current
                        }
                    }
                }

                Text("ENGLISH VARIANT")
                    .font(WcFont.micro)
                    .tracking(0.8)
                    .foregroundStyle(t.inkDim)
                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach([
                        (ResolvedUnitPrefs.langAuto, "Auto"),
                        (ResolvedUnitPrefs.langEnUS, "English (US)"),
                        (ResolvedUnitPrefs.langEnAU, "English (AU)"),
                        (ResolvedUnitPrefs.langEnGB, "English (UK)"),
                    ], id: \.0) { key, label in
                        WcChip(label, symbol: "globe", active: app.config.englishVariant.caseInsensitiveCompare(key) == .orderedSame) {
                            app.configStore.update { $0.englishVariant = key }
                            app.config = app.configStore.current
                        }
                    }
                }
            }
        }
    }

    // MARK: - Diagnostics & Crash Telemetry

    private var diagnosticsAndTelemetrySection: some View {
        let telemetry = CrashTelemetryManager.shared
        return WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader(
                    "Diagnostics & Privacy",
                    subtitle: "\(telemetry.reports.count) local report(s) · tokens, URLs & GPS are redacted"
                )

                Toggle(isOn: Binding(
                    get: { app.config.redactHardwareIds },
                    set: { enabled in app.setRedactHardwareIds(enabled) }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Hide Hardware IDs (Screen-Share Mode)")
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                        Text("Masks LAN IPs, MAC/BSSID addresses & coordinates across screens and logs")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                }
                .tint(t.accent)

                Toggle(isOn: Binding(
                    get: { app.config.crashTelemetryEnabled },
                    set: { enabled in
                        app.configStore.update { $0.crashTelemetryEnabled = enabled }
                        app.config = app.configStore.current
                    }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Opt-in Crash Upload")
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                        Text("Off by default. Sends scrubbed Sentry Envelope / webhook reports only when enabled.")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                }
                .tint(t.accent)

                if app.config.crashTelemetryEnabled {
                    TextField("Sentry DSN or HTTPS webhook URL", text: $telemetryEndpointDraft)
                        .textFieldStyle(.roundedBorder)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()

                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        WcChip("Save Endpoint", symbol: "checkmark.circle") {
                            let clean = telemetryEndpointDraft.trimmingCharacters(in: .whitespacesAndNewlines)
                            app.configStore.update { $0.crashTelemetryEndpoint = clean }
                            app.config = app.configStore.current
                            telemetryStatus = "Endpoint saved."
                        }
                        WcChip("Upload Pending", symbol: "icloud.and.arrow.up", active: true) {
                            Task {
                                await telemetry.uploadPendingIfEnabled()
                                telemetryStatus = telemetry.lastUploadSummary ?? "No pending reports or HTTPS endpoint not set."
                            }
                        }
                    }
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    WcChip("Copy Support Bundle", symbol: "doc.on.doc") {
                        let bundle = telemetry.buildRedactedSupportBundle()
                        UIPasteboard.general.string = bundle
                        telemetryStatus = "Copied redacted support bundle (\(bundle.count) chars)."
                    }
                    WcChip("Record Test Diagnostic", symbol: "ladybug") {
                        telemetry.recordTestDiagnostic()
                        telemetryStatus = "Recorded local test diagnostic."
                    }
                    if !telemetry.reports.isEmpty {
                        WcChip("Clear Logs (\(telemetry.reports.count))", symbol: "trash") {
                            telemetry.clearReports()
                            telemetryStatus = "Cleared local diagnostic logs."
                        }
                    }
                }

                if let telemetryStatus {
                    Text(telemetryStatus)
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.accent)
                }
            }
        }
    }

    // MARK: - Account & Build

    private var accountSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Account")

                infoRow("App", value: "House Control iOS · Native SwiftUI")

                if !app.forcedKidMode {
                    Button {
                        Haptics.warning()
                        showSignOutConfirm = true
                    } label: {
                        HStack {
                            Image(systemName: "rectangle.portrait.and.arrow.right")
                            Text("Sign Out")
                                .font(WcFont.bodySmSemi)
                        }
                        .foregroundStyle(t.alert)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.alert.opacity(0.12)))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    // MARK: - JSON Config Sheet

    private var jsonConfigSheet: some View {
        NavigationStack {
            VStack(spacing: 12) {
                TextEditor(text: $jsonDraft)
                    .font(.system(size: 12, design: .monospaced))
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.sunken))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(t.border, lineWidth: 1))

                if let jsonError {
                    Text(jsonError)
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.alert)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }

                HStack(spacing: 10) {
                    Button {
                        UIPasteboard.general.string = jsonDraft
                        Haptics.success()
                        app.showToast("Copied configuration JSON")
                    } label: {
                        Label("Copy", systemImage: "doc.on.doc")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.ink)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.sunken))
                    }
                    .buttonStyle(.plain)

                    Button {
                        switch app.configStore.importJson(jsonDraft) {
                        case .success:
                            Haptics.success()
                            syncStatus = "Imported JSON configuration."
                            showJsonSheet = false
                        case .failure(let err):
                            Haptics.warning()
                            jsonError = err.localizedDescription
                        }
                    } label: {
                        Text("Apply JSON")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.accent))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(16)
            .background(t.canvas.ignoresSafeArea())
            .navigationTitle("Configuration JSON")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Close") { showJsonSheet = false }
                }
            }
        }
    }

    // MARK: - Helpers

    private func infoRow(_ label: String, value: String) -> some View {
        HStack(spacing: 12) {
            Text(label)
                .font(WcFont.bodySm)
                .foregroundStyle(t.inkMuted)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
            Spacer(minLength: 8)
            Text(value)
                .font(WcFont.bodySmSemi)
                .foregroundStyle(t.ink)
                .lineLimit(1)
                .truncationMode(.middle)
        }
    }

    private func pullConfig() async {
        syncing = true
        defer { syncing = false }
        let res = await app.pullSharedConfig()
        switch res {
        case .success(true):
            Haptics.success()
            syncStatus = "Pulled shared household config from Home Assistant."
        case .success(false):
            syncStatus = "No shared household config found on Home Assistant yet."
        case .failure(let err):
            Haptics.warning()
            syncStatus = "Pull failed: \(err.localizedDescription)"
        }
    }

    private func pushConfig() async {
        syncing = true
        defer { syncing = false }
        let res = await app.pushSharedConfig()
        switch res {
        case .success:
            Haptics.success()
            syncStatus = "Pushed shared household config to Home Assistant."
        case .failure(let err):
            Haptics.warning()
            syncStatus = "Push failed: \(err.localizedDescription)"
        }
    }
}

// MARK: - Menu Order Reorder Sheet

private struct MenuOrderSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                ForEach(app.tabOrder) { tab in
                    HStack(spacing: 12) {
                        Image(systemName: tab.symbolName)
                            .foregroundStyle(t.accent)
                            .frame(width: 24)
                        Text(tab.rawValue)
                            .font(WcFont.bodyMedium)
                    }
                }
                .onMove { src, dst in
                    app.moveTab(from: src, to: dst)
                }
            }
            .environment(\.editMode, .constant(.active))
            .navigationTitle("Menu Order")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Reset") { app.resetTabOrder() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                        .font(WcFont.bodySmSemi)
                }
            }
        }
    }
}

// MARK: - Overview Card Order & Visibility Sheet

struct OverviewCustomizeSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(app.overviewOrder) { card in
                        let visible = !app.hiddenOverviewCards.contains(card)
                        HStack(spacing: 12) {
                            Image(systemName: card.symbolName)
                                .foregroundStyle(visible ? t.accent : t.inkDim)
                                .frame(width: 24)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(card.label)
                                    .font(WcFont.bodyMedium)
                                    .foregroundStyle(visible ? t.ink : t.inkMuted)
                                Text(visible ? (card.isConditional ? "Shows when active" : "Always shown") : "Hidden on this device")
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkDim)
                            }
                            Spacer()
                            Toggle("", isOn: Binding(
                                get: { visible },
                                set: { app.setOverviewCardVisible(card, visible: $0) }
                            ))
                            .labelsHidden()
                        }
                        .opacity(visible ? 1.0 : 0.55)
                    }
                    .onMove { src, dst in
                        app.moveOverviewCard(from: src, to: dst)
                    }
                } footer: {
                    Text("Drag the handles on the right to reorder cards on this device, or switch off any card to hide it.")
                }
            }
            .environment(\.editMode, .constant(.active))
            .navigationTitle("Overview Cards")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Reset") {
                        Haptics.light()
                        app.resetOverviewLayout()
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                        .font(WcFont.bodySmSemi)
                }
            }
        }
    }
}

// MARK: - Doorbell Camera, Trigger Sensor & Quick Replies Editor

struct DoorbellConfigSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var cameraId = ""
    @State private var triggerId = ""
    @State private var speakerId = ""
    @State private var lightId = ""
    @State private var scriptId = ""
    @State private var replies: [String] = []
    @State private var newPhrase = ""

    var body: some View {
        let entities = app.haState.entities
        let cameras = EntityResolver.cameras(entities: entities)
        let triggers = EntityResolver.doorbellTriggerCandidates(entities: entities)
        let speakers = EntityResolver.intercomSpeakers(
            config: app.config,
            entities: app.visibleEntities,
            platformOf: app.haState.platformOf,
            deviceOf: app.haState.deviceOf,
            areaOf: app.haState.areaOf
        )
        let lights = entities.values.filter { $0.domain == "light" && $0.available }.sorted { $0.name.lowercased() < $1.name.lowercased() }
        let scripts = entities.values.filter { $0.domain == "script" && $0.available }.sorted { $0.name.lowercased() < $1.name.lowercased() }

        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Quick Reply Buttons")
                                ForEach(Array(replies.enumerated()), id: \.offset) { idx, phrase in
                                    HStack {
                                        Text(phrase)
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(t.ink)
                                        Spacer(minLength: 8)
                                        if replies.count > 1 {
                                            Button {
                                                replies.remove(at: idx)
                                            } label: {
                                                Image(systemName: "trash")
                                                    .font(.system(size: 13))
                                                    .foregroundStyle(t.inkMuted)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 9)
                                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                }

                                HStack(spacing: 8) {
                                    TextField("Add quick reply…", text: $newPhrase)
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.ink)
                                        .padding(10)
                                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                                    Button {
                                        let trimmed = newPhrase.trimmingCharacters(in: .whitespacesAndNewlines)
                                        guard !trimmed.isEmpty else { return }
                                        replies.append(trimmed)
                                        newPhrase = ""
                                    } label: {
                                        Image(systemName: "plus")
                                            .font(.system(size: 16, weight: .bold))
                                            .foregroundStyle(.white)
                                            .frame(width: 40, height: 40)
                                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(newPhrase.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                                }
                            }
                        }

                        if !cameras.isEmpty {
                            pickerCard(title: "Doorbell Camera", selected: $cameraId, options: cameras, emptyLabel: "Auto")
                        }
                        if !triggers.isEmpty {
                            pickerCard(title: "Ring Trigger Sensor", selected: $triggerId, options: triggers, emptyLabel: "Auto")
                        }
                        if !speakers.isEmpty {
                            pickerCard(title: "Doorbell / Entry Speaker", selected: $speakerId, options: Array(speakers.prefix(10)), emptyLabel: "Auto")
                        }
                        if !lights.isEmpty {
                            let porchLikes = lights.filter { e in
                                let low = "\(e.id.lowercased()) \(e.name.lowercased())"
                                return ["porch", "front", "entry", "door", "garden", "outside", "exterior", "verand"].contains { low.contains($0) }
                            }
                            pickerCard(title: "Porch / Entry Light", selected: $lightId, options: Array((porchLikes.isEmpty ? lights : porchLikes).prefix(10)), emptyLabel: "Auto")
                        }
                        if !scripts.isEmpty {
                            pickerCard(title: "Custom Reply Script (Optional)", selected: $scriptId, options: Array(scripts.prefix(8)), emptyLabel: "None")
                        }
                    }
                    .padding(16)
                    .frame(maxWidth: 680)
                    .frame(maxWidth: .infinity)
                }
            }
            .navigationTitle("Doorbell Setup")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Save") {
                        app.configStore.update { cfg in
                            cfg.entities.doorbellCamera = cameraId
                            cfg.entities.doorbellTrigger = triggerId
                            cfg.entities.doorbellSpeaker = speakerId
                            cfg.entities.doorbellLight = lightId
                            cfg.entities.doorbellReplyScript = scriptId
                            cfg.entities.doorbellQuickReplies = replies.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
                        }
                        Haptics.success()
                        app.showToast("Saved doorbell setup")
                        dismiss()
                    }
                    .font(WcFont.bodySmSemi)
                }
            }
            .onAppear {
                let ec = app.config.entities
                cameraId = ec.doorbellCamera
                triggerId = ec.doorbellTrigger
                speakerId = ec.doorbellSpeaker
                lightId = ec.doorbellLight
                scriptId = ec.doorbellReplyScript
                replies = EntityResolver.doorbellQuickReplies(config: app.config)
            }
        }
    }

    private func pickerCard(title: String, selected: Binding<String>, options: [Entity], emptyLabel: String) -> some View {
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader(title)
                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    WcChip(emptyLabel, active: selected.wrappedValue.isEmpty) {
                        selected.wrappedValue = ""
                    }
                    ForEach(options) { opt in
                        WcChip(opt.name, active: selected.wrappedValue == opt.id) {
                            selected.wrappedValue = opt.id
                        }
                    }
                }
            }
        }
    }
}
