import HouseCore
import Network
import SwiftUI
import UIKit

/// 3-step first-run and re-runnable setup wizard matching Android `SetupWizard.kt`:
/// Step 0: Home Name + Home Assistant URL(s) + Long-Lived Access Token or OAuth2 sign-in
/// Step 2: Summary, Auto-Detect Entities & Launch
struct SetupWizardView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let initialStep: Int
    let canCancel: Bool
    let onCancel: (() -> Void)?

    @State private var step: Int = 0
    @State private var homeName: String = ""
    @State private var haLocalUrl: String = ""
    @State private var haRemoteUrl: String = ""
    @State private var authMode: String = AppConfig.authToken
    @State private var token: String = ""
    @State private var showToken: Bool = false
    @State private var oauthClientId: String = ""

    @State private var enable3d: Bool = false
    @State private var houseLocalUrl: String = ""
    @State private var houseRemoteUrl: String = ""

    @State private var busy: Bool = false
    @State private var errorMsg: String?
    @State private var statusMsg: String?
    @State private var didSeed: Bool = false
    @State private var bonjourBrowser: BonjourHaBrowser?
    @State private var discoveredServers: [DiscoveredBonjourHa] = []
    @State private var showQrScanner: Bool = false
    @State private var scannedPairUri: String = ""
    @State private var scannedPairPin: String = ""
    @State private var showLanPairEntry: Bool = false
    @State private var showSampleHomePreview: Bool = false

    init(initialStep: Int = 0, canCancel: Bool = false, onCancel: (() -> Void)? = nil) {
        self.initialStep = initialStep
        self.canCancel = canCancel
        self.onCancel = onCancel
    }

    var body: some View {
        ZStack {
            t.canvas.ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    header
                    stepIndicator

                    switch step {
                    case 0: homeAssistantStep
                    default: summaryStep
                    }
                }
                .frame(maxWidth: 560)
                .padding(.horizontal, 20)
                .padding(.vertical, 24)
                .frame(maxWidth: .infinity)
            }
        }
        .onAppear {
            guard !didSeed else { return }
            didSeed = true
            let cfg = app.config
            step = min(max(initialStep, 0), 2)
            homeName = cfg.homeName
            haLocalUrl = cfg.haLocalUrl
            haRemoteUrl = cfg.haRemoteUrl
            authMode = cfg.authMode.isEmpty ? AppConfig.authToken : cfg.authMode
            oauthClientId = cfg.oauthClientId
            enable3d = cfg.effectiveEnable3d
            houseLocalUrl = cfg.houseLocalUrl
            houseRemoteUrl = cfg.houseRemoteUrl
            let browser = BonjourHaBrowser { list in
                discoveredServers = list
            }
            bonjourBrowser = browser
            browser.start()
        }
        .onDisappear {
            bonjourBrowser?.stop()
        }
        .sheet(isPresented: $showQrScanner) {
            QrScannerSheet(
                title: "Scan Setup QR",
                subtitle: "Point camera at a Home Assistant or Invite QR code",
                onScanned: { code in
                    handleScannedQr(code)
                }
            )
        }
        .sheet(isPresented: $showSampleHomePreview) {
            SampleHomePreviewView()
                .environment(\.wcTokens, t)
        }
    }

    // MARK: - Header & Stepper

    private var header: some View {
        HStack(spacing: 12) {
            ZStack {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(t.accent.opacity(0.16))
                    .frame(width: 46, height: 46)
                Image(systemName: "house.and.flag.fill")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(t.accent)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text("House Control")
                    .font(WcFont.headlineSm)
                    .foregroundStyle(t.ink)
                Text(stepSubtitle)
                    .font(WcFont.bodySm)
                    .foregroundStyle(t.inkMuted)
            }
            Spacer()
            if canCancel, let onCancel {
                Button("Cancel") {
                    Haptics.light()
                    onCancel()
                }
                .font(WcFont.bodySmSemi)
                .foregroundStyle(t.inkMuted)
            }
        }
    }

    private var stepSubtitle: String {
        switch step {
        case 0: return "Connect your Home Assistant"
        default: return "Ready to launch"
        }
    }

    private var stepIndicator: some View {
        let labels = ["Home Assistant", "Finish"]
        return HStack(spacing: 8) {
            ForEach(0..<labels.count, id: \.self) { idx in
                let active = idx == step
                let done = idx < step
                HStack(spacing: 6) {
                    ZStack {
                        Circle()
                            .fill(done ? t.accent2 : (active ? t.accent : t.sunken))
                            .frame(width: 22, height: 22)
                        if done {
                            Image(systemName: "checkmark")
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(.white)
                        } else {
                            Text("\(idx + 1)")
                                .font(WcFont.micro)
                                .foregroundStyle(active ? .white : t.inkMuted)
                        }
                    }
                    Text(labels[idx])
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(active ? t.ink : t.inkMuted)
                        .lineLimit(1)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .frame(maxWidth: .infinity)
                .background(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(active ? t.surface : t.sunken.opacity(0.6))
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .strokeBorder(active ? t.accent.opacity(0.5) : t.border, lineWidth: 1)
                )
            }
        }
    }

    // MARK: - Step 0: Home Assistant & Auth

    private var homeAssistantStep: some View {
        VStack(alignment: .leading, spacing: 14) {
            WcCard(padding: 20) {
                VStack(alignment: .leading, spacing: 14) {
                    WcSectionHeader("Home & Server")

                    if !discoveredServers.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("DISCOVERED ON YOUR WI-FI")
                                .font(WcFont.micro)
                                .foregroundStyle(t.accent2)
                            ForEach(discoveredServers) { srv in
                                let sel = haLocalUrl.caseInsensitiveCompare(srv.url) == .orderedSame
                                Button {
                                    Haptics.selection()
                                    haLocalUrl = srv.url
                                    if homeName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                        homeName = srv.name
                                    }
                                } label: {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(srv.name).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                            Text(srv.url).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                        }
                                        Spacer()
                                        Text(sel ? "Selected" : "Use")
                                            .font(WcFont.micro)
                                            .foregroundStyle(t.accent)
                                    }
                                    .padding(10)
                                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    labeledField("Home Name (optional)", placeholder: "e.g. Our House", text: $homeName)
                    labeledField(
                        "Local Home Assistant URL",
                        placeholder: "http://homeassistant.local:8123",
                        text: $haLocalUrl,
                        keyboard: .URL
                    )
                    labeledField(
                        "Remote Home Assistant URL (optional)",
                        placeholder: "https://ha.yourdomain.com",
                        text: $haRemoteUrl,
                        keyboard: .URL
                    )

                    HStack(spacing: 10) {
                        Button {
                            Haptics.light()
                            showQrScanner = true
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "qrcode.viewfinder")
                                Text("Scan QR Code")
                                    .font(WcFont.bodySmSemi)
                            }
                            .foregroundStyle(t.accent)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 9)
                            .background(Capsule().fill(t.accent.opacity(0.12)))
                        }
                        .buttonStyle(.plain)

                        Button {
                            Haptics.light()
                            showLanPairEntry.toggle()
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "iphone.and.arrow.forward")
                                Text("Have an Invite Link?")
                                    .font(WcFont.bodySmSemi)
                            }
                            .foregroundStyle(t.inkMuted)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 9)
                            .background(Capsule().fill(t.sunken))
                        }
                        .buttonStyle(.plain)
                    }

                    if showLanPairEntry {
                        VStack(alignment: .leading, spacing: 10) {
                            labeledField(
                                "Invite Link (housepair://ip:port/token)",
                                placeholder: "housepair://192.168.1.50:...",
                                text: $scannedPairUri,
                                keyboard: .URL
                            )
                            labeledField(
                                "6-Digit Confirmation PIN",
                                placeholder: "000000",
                                text: $scannedPairPin,
                                keyboard: .numberPad
                            )
                            Button {
                                Task { await receiveLanPairing() }
                            } label: {
                                Text(busy ? "Connecting…" : "Connect & Import Invite")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(.white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 11)
                                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent2))
                            }
                            .buttonStyle(.plain)
                            .disabled(busy || scannedPairUri.isEmpty || scannedPairPin.filter(\.isNumber).count != 6)
                        }
                        .padding(12)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.sunken))
                    }

                    Button {
                        Haptics.light()
                        showSampleHomePreview = true
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "play.house.fill")
                            Text("Try a Sample Home (Offline)")
                                .font(WcFont.bodySmSemi)
                        }
                        .foregroundStyle(t.accent2)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 9)
                        .background(Capsule().fill(t.accent2.opacity(0.12)))
                    }
                    .buttonStyle(.plain)
                }
            }

            WcCard(padding: 20) {
                VStack(alignment: .leading, spacing: 14) {
                    WcSectionHeader("Authentication")

                    HStack(spacing: 8) {
                        WcChip(
                            "Access Token",
                            symbol: "key.fill",
                            active: authMode == AppConfig.authToken
                        ) {
                            authMode = AppConfig.authToken
                            errorMsg = nil
                        }
                        WcChip(
                            "OAuth Sign-In",
                            symbol: "safari.fill",
                            active: authMode == AppConfig.authOAuth
                        ) {
                            authMode = AppConfig.authOAuth
                            errorMsg = nil
                        }
                    }

                    if authMode == AppConfig.authToken {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("Long-Lived Access Token")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.inkMuted)
                            HStack(spacing: 8) {
                                Group {
                                    if showToken {
                                        TextField("Paste token from HA Profile → Security", text: $token)
                                    } else {
                                        SecureField("Paste token from HA Profile → Security", text: $token)
                                    }
                                }
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .font(WcFont.body)
                                .foregroundStyle(t.ink)

                                Button {
                                    showToken.toggle()
                                } label: {
                                    Image(systemName: showToken ? "eye.slash" : "eye")
                                        .foregroundStyle(t.inkMuted)
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(12)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))

                            if app.signedIn && token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                Text("Already signed in — leave blank to keep your saved token, or paste a new one.")
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.accent2)
                            }
                        }
                    } else {
                        labeledField(
                            "OAuth Client ID URL",
                            placeholder: "https://ha.yourdomain.com/",
                            text: $oauthClientId,
                            keyboard: .URL
                        )
                        Text("Home Assistant IndieAuth uses your hosted app client URL and redirects back to \(AppState.authScheme)://auth.")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }

                    feedbackBanners

                    HStack(spacing: 10) {
                        if authMode == AppConfig.authToken {
                            Button {
                                Task { await verifyAndContinueWithToken() }
                            } label: {
                                HStack(spacing: 8) {
                                    if busy { ProgressView().tint(.white) }
                                    Text(busy ? "Testing…" : (token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && app.signedIn ? "Keep Token & Next" : "Test & Continue"))
                                        .font(WcFont.bodySmSemi)
                                }
                                .foregroundStyle(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 14)
                                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.accent))
                            }
                            .buttonStyle(.plain)
                            .disabled(busy)
                        } else {
                            Button {
                                Task { await launchOAuth() }
                            } label: {
                                HStack(spacing: 8) {
                                    if busy { ProgressView().tint(.white) }
                                    Image(systemName: "safari.fill")
                                    Text(busy ? "Signing in…" : "Sign in with Home Assistant")
                                        .font(WcFont.bodySmSemi)
                                }
                                .foregroundStyle(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 14)
                                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.accent))
                            }
                            .buttonStyle(.plain)
                            .disabled(busy)
                        }
                    }
                }
            }
        }
    }

    // MARK: - Step 2: Summary & Finish

    private var summaryStep: some View {
        WcCard(padding: 20) {
            VStack(alignment: .leading, spacing: 14) {
                WcSectionHeader("Review Setup")

                summaryRow("Home", value: homeName.isEmpty ? app.homeName : homeName)
                summaryRow("Local HA", value: AppConfig.normalizeUrl(haLocalUrl).isEmpty ? "Not set" : AppConfig.normalizeUrl(haLocalUrl))
                summaryRow("Remote HA", value: AppConfig.normalizeUrl(haRemoteUrl).isEmpty ? "Not set" : AppConfig.normalizeUrl(haRemoteUrl))
                summaryRow("Auth", value: authMode == AppConfig.authOAuth ? "OAuth2" : "Long-Lived Token")
                summaryRow("Discovered", value: "\(app.haState.entities.count) entities · \(app.haState.areas.count) areas")

                if !app.haState.entities.isEmpty {
                    let lights = app.haState.entities.values.filter { $0.domain == "light" }.count
                    let climates = app.haState.entities.values.filter { $0.domain == "climate" }.count
                    let security = app.haState.entities.values.filter { ["lock", "camera", "alarm_control_panel"].contains($0.domain) }.count
                    let evs = app.haState.entities.values.filter { $0.id.contains("battery_level") || $0.id.contains("charge") }.count
                    VStack(alignment: .leading, spacing: 6) {
                        Text("YOUR HOME, DISCOVERED")
                            .font(WcFont.micro)
                            .tracking(0.8)
                            .foregroundStyle(t.accent)
                        Text("\(app.haState.areas.count) areas · \(lights) lights · \(climates) climate · \(security) security\(evs > 0 ? " · EV/energy ready" : "")")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.ink)
                    }
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent.opacity(0.10)))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.accent.opacity(0.28), lineWidth: 1))
                }

                if !app.haState.entities.isEmpty {
                    Button {
                        let count = app.runAutoDetect()
                        statusMsg = count > 0
                            ? "Auto-detected \(count) entity mappings from Home Assistant."
                            : "Entity mappings are already up to date."
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "sparkles")
                            Text("Auto-Detect Solar, EV, Pool & Appliances")
                                .font(WcFont.bodySmSemi)
                        }
                        .foregroundStyle(t.accent)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.accent.opacity(0.12)))
                    }
                    .buttonStyle(.plain)
                }

                feedbackBanners

                HStack(spacing: 10) {
                    Button {
                        Haptics.light()
                        step = 2
                    } label: {
                        Text("Back")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.ink)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.sunken))
                    }
                    .buttonStyle(.plain)

                    Button {
                        Task {
                            Haptics.success()
                            await app.finishSetupWizard(with: makeDraft(complete: true))
                        }
                    } label: {
                        Text("Launch Console")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.accent2))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    // MARK: - Helpers & Actions

    private func makeDraft(complete: Bool) -> AppConfig {
        var draft = app.config
        draft.homeName = homeName.trimmingCharacters(in: .whitespacesAndNewlines)
        draft.haLocalUrl = AppConfig.normalizeUrl(haLocalUrl)
        draft.haRemoteUrl = AppConfig.normalizeUrl(haRemoteUrl)
        draft.authMode = authMode
        draft.oauthClientId = oauthClientId.trimmingCharacters(in: .whitespacesAndNewlines)
        draft.enable3d = enable3d
        draft.device3dOverride = nil
        draft.houseLocalUrl = AppConfig.normalizeUrl(houseLocalUrl)
        draft.houseRemoteUrl = AppConfig.normalizeUrl(houseRemoteUrl)
        draft.setupComplete = complete
        return draft
    }

    private func verifyAndContinueWithToken() async {
        let local = AppConfig.normalizeUrl(haLocalUrl)
        let remote = AppConfig.normalizeUrl(haRemoteUrl)
        let testUrl = local.isEmpty ? remote : local
        guard !testUrl.isEmpty else {
            errorMsg = "Enter at least one Home Assistant URL (local or remote)."
            return
        }
        let cleanToken = token.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleanToken.isEmpty && app.signedIn {
            errorMsg = nil
            statusMsg = "Keeping existing access token."
            app.configStore.save(makeDraft(complete: app.config.setupComplete))
            step = 2
            return
        }
        busy = true
        errorMsg = nil
        statusMsg = nil
        defer { busy = false }

        let res = await app.auth.testConnection(baseURL: testUrl, token: cleanToken)
        switch res {
        case .success(let detectedName):
            if homeName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && detectedName != "Home Assistant" {
                homeName = detectedName
            }
            await app.saveLongLivedLogin(
                haLocalUrl: local,
                haRemoteUrl: remote,
                homeName: homeName,
                token: cleanToken,
                markSetupComplete: false
            )
            Haptics.success()
            statusMsg = "Connected to \(detectedName)."
            step = 2
        case .failure(let err):
            Haptics.warning()
            errorMsg = err.localizedDescription
        }
    }

    private func launchOAuth() async {
        let local = AppConfig.normalizeUrl(haLocalUrl)
        let remote = AppConfig.normalizeUrl(haRemoteUrl)
        guard !local.isEmpty || !remote.isEmpty else {
            errorMsg = "Enter at least one Home Assistant URL first."
            return
        }
        guard !oauthClientId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            errorMsg = "Enter your OAuth Client ID URL."
            return
        }
        busy = true
        errorMsg = nil
        statusMsg = nil
        defer { busy = false }

        let ok = await app.startOAuthSignIn(
            haLocalUrl: local,
            haRemoteUrl: remote,
            homeName: homeName,
            oauthClientId: oauthClientId
        )
        if ok {
            Haptics.success()
            statusMsg = "Signed in with Home Assistant."
            step = 2
        } else {
            Haptics.warning()
            errorMsg = app.authError ?? "OAuth sign-in was cancelled or rejected."
        }
    }

    private func handleScannedQr(_ code: String) {
        errorMsg = nil
        statusMsg = nil
        if let pair = HouseV28ParityModels.parsePairingUri(code) {
            Task { await redeemDevicePairingUri(pair) }
            return
        }
        switch QrOnboardingPayload.parse(code) {
        case .haUrl(let url):
            if Endpoints.isLocalAddress(url) { haLocalUrl = url } else { haRemoteUrl = url }
            statusMsg = "Imported Home Assistant address from QR."
        case .companionJson(let baseUrl, let qrToken):
            if Endpoints.isLocalAddress(baseUrl) { haLocalUrl = baseUrl } else { haRemoteUrl = baseUrl }
            if let qrToken, !qrToken.isEmpty {
                authMode = AppConfig.authToken
                token = qrToken
                statusMsg = "Imported server URL and token from QR."
            } else {
                statusMsg = "Imported Home Assistant address from QR."
            }
        case .pairingLink(let uri, _, _, _):
            scannedPairUri = uri
            showLanPairEntry = true
            statusMsg = "Scanned invite link — enter the 6-digit PIN from your other screen."
        case .invalid(let msg):
            errorMsg = msg
        }
    }

    private func redeemDevicePairingUri(_ parsed: AlertCallsAndPairing.ParsedPairingURI) async {
        busy = true; errorMsg = nil; statusMsg = nil; defer { busy = false }
        do {
            let res = try await QrDevicePairingHelper.redeem(parsed: parsed, deviceName: UIDevice.current.name, tlsPinStore: app.tlsPinStore)
            let isRem = parsed.baseURL.lowercased().hasPrefix("https://")
            await app.saveLongLivedLogin(haLocalUrl: isRem ? haLocalUrl : parsed.baseURL, haRemoteUrl: isRem ? parsed.baseURL : haRemoteUrl, homeName: res.homeName.isEmpty ? homeName : res.homeName, token: res.token, markSetupComplete: false)
            Haptics.success(); statusMsg = "Paired with Home Assistant."; step = 2
        } catch { Haptics.warning(); errorMsg = error.localizedDescription }
    }

    private func receiveLanPairing() async {
        busy = true
        errorMsg = nil
        statusMsg = nil
        defer { busy = false }
        do {
            let bundle = try await LanPairingClient.receiveBundle(
                rawUri: scannedPairUri,
                pin: scannedPairPin,
                http: URLSessionHTTPTransport(tlsPinStore: app.tlsPinStore)
            )
            if !bundle.homeName.isEmpty { homeName = bundle.homeName }
            if !bundle.haLocalUrl.isEmpty { haLocalUrl = bundle.haLocalUrl }
            if !bundle.haRemoteUrl.isEmpty { haRemoteUrl = bundle.haRemoteUrl }
            authMode = bundle.authMode
            if !bundle.oauthClientId.isEmpty { oauthClientId = bundle.oauthClientId }
            showLanPairEntry = false
            if let llat = bundle.llatToken, !llat.isEmpty {
                token = llat
                await app.saveLongLivedLogin(
                    haLocalUrl: AppConfig.normalizeUrl(haLocalUrl),
                    haRemoteUrl: AppConfig.normalizeUrl(haRemoteUrl),
                    homeName: homeName,
                    token: llat,
                    markSetupComplete: false
                )
                Haptics.success()
                statusMsg = "Joined \(homeName.isEmpty ? "Home" : homeName) via LAN pairing."
                step = 2
            } else {
                statusMsg = "Imported home settings — finish signing in with your HA account."
            }
        } catch {
            Haptics.warning()
            errorMsg = error.localizedDescription
        }
    }

    @ViewBuilder
    private var feedbackBanners: some View {
        if let errorMsg, !errorMsg.isEmpty {
            HStack(spacing: 8) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .foregroundStyle(t.alert)
                Text(errorMsg)
                    .font(WcFont.bodySm)
                    .foregroundStyle(t.alert)
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.alert.opacity(0.12)))
        }
        if let statusMsg, !statusMsg.isEmpty {
            HStack(spacing: 8) {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundStyle(t.accent2)
                Text(statusMsg)
                    .font(WcFont.bodySm)
                    .foregroundStyle(t.accent2)
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent2.opacity(0.12)))
        }
    }

    private func labeledField(
        _ label: String,
        placeholder: String,
        text: Binding<String>,
        keyboard: UIKeyboardType = .default
    ) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label)
                .font(WcFont.bodySmSemi)
                .foregroundStyle(t.inkMuted)
            TextField(placeholder, text: text)
                .keyboardType(keyboard)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .font(WcFont.body)
                .foregroundStyle(t.ink)
                .padding(12)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))
        }
    }

    private func summaryRow(_ title: String, value: String) -> some View {
        HStack {
            Text(title)
                .font(WcFont.bodySm)
                .foregroundStyle(t.inkMuted)
            Spacer()
            Text(value)
                .font(WcFont.bodySmSemi)
                .foregroundStyle(t.ink)
                .lineLimit(1)
        }
    }
}

private struct DiscoveredBonjourHa: Identifiable, Equatable {
    let id: String
    let name: String
    let url: String
}

@MainActor
private final class BonjourHaBrowser {
    private var browser: NWBrowser?
    private let onUpdate: @MainActor ([DiscoveredBonjourHa]) -> Void

    init(onUpdate: @escaping @MainActor ([DiscoveredBonjourHa]) -> Void) {
        self.onUpdate = onUpdate
    }

    func start() {
        stop()
        let desc = NWBrowser.Descriptor.bonjourWithTXTRecord(type: "_home-assistant._tcp", domain: nil)
        let b = NWBrowser(for: desc, using: .tcp)
        b.browseResultsChangedHandler = { [weak self] results, _ in
            let parsed: [DiscoveredBonjourHa] = results.compactMap { res in
                guard case let .service(name, _, _, _) = res.endpoint else { return nil }
                var resolvedUrl = ""
                if case let .bonjour(txt) = res.metadata {
                    for key in ["internal_url", "base_url"] {
                        if case let .string(val) = txt.getEntry(for: key), Endpoints.isLocalAddress(val.trimmingCharacters(in: .whitespacesAndNewlines)) {
                            resolvedUrl = AppConfig.normalizeUrl(val.trimmingCharacters(in: .whitespacesAndNewlines), defaultHttps: false); break
                        }
                    }
                }
                if resolvedUrl.isEmpty {
                    let slug = name.lowercased().replacingOccurrences(of: " ", with: "-").filter { $0.isLetter || $0.isNumber || $0 == "-" }
                    if !slug.isEmpty { resolvedUrl = "http://\(slug).local:8123" }
                }
                return resolvedUrl.isEmpty ? nil : DiscoveredBonjourHa(id: resolvedUrl, name: name, url: resolvedUrl)
            }.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
            Task { @MainActor [weak self] in self?.onUpdate(parsed) }
        }
        b.start(queue: .global(qos: .utility)); browser = b
    }
    func stop() { browser?.cancel(); browser = nil }
}
