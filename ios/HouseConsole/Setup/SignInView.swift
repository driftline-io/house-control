import SwiftUI
import HouseCore

/// Re-authentication view shown when server URLs are already configured but credentials were signed out.
struct SignInView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var token: String = ""
    @State private var busy: Bool = false
    @State private var errorMsg: String?

    var body: some View {
        ZStack {
            t.canvas.ignoresSafeArea()
            VStack(spacing: 20) {
                ZStack {
                    RoundedRectangle(cornerRadius: 20, style: .continuous)
                        .fill(t.accent.opacity(0.16))
                        .frame(width: 64, height: 64)
                    Image(systemName: "house.and.flag.fill")
                        .font(.system(size: 28, weight: .semibold))
                        .foregroundStyle(t.accent)
                }

                VStack(spacing: 6) {
                    Text(app.homeName)
                        .font(WcFont.headlineLg)
                        .foregroundStyle(t.ink)
                    Text("Sign in to reconnect to Home Assistant.")
                        .font(WcFont.body)
                        .foregroundStyle(t.inkMuted)
                        .multilineTextAlignment(.center)
                }

                WcCard(padding: 20) {
                    VStack(alignment: .leading, spacing: 14) {
                        if app.config.authMode == AppConfig.authOAuth && !app.config.oauthClientId.isEmpty {
                            Button {
                                Task { await signInOAuth() }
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
                        } else {
                            SecureField("Long-Lived Access Token", text: $token)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .font(WcFont.body)
                                .foregroundStyle(t.ink)
                                .padding(12)
                                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))

                            Button {
                                Task { await signInToken() }
                            } label: {
                                HStack(spacing: 8) {
                                    if busy { ProgressView().tint(.white) }
                                    Text(busy ? "Connecting…" : "Connect")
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

                        if let err = errorMsg ?? app.authError, !err.isEmpty {
                            Text(err)
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.alert)
                        }
                    }
                }

                Button("Change Server or Setup Options") {
                    app.openSetup(step: 0)
                }
                .font(WcFont.bodySmSemi)
                .foregroundStyle(t.inkMuted)
            }
            .frame(maxWidth: 440)
            .padding(24)
        }
    }

    private func signInToken() async {
        let base = app.config.haLocalUrl.isEmpty ? app.config.haRemoteUrl : app.config.haLocalUrl
        busy = true
        errorMsg = nil
        defer { busy = false }
        let res = await app.auth.testConnection(baseURL: base, token: token)
        switch res {
        case .success(let name):
            await app.saveLongLivedLogin(
                haLocalUrl: app.config.haLocalUrl,
                haRemoteUrl: app.config.haRemoteUrl,
                homeName: app.config.homeName.isEmpty ? name : app.config.homeName,
                token: token
            )
            Haptics.success()
        case .failure(let err):
            Haptics.warning()
            errorMsg = err.localizedDescription
        }
    }

    private func signInOAuth() async {
        busy = true
        errorMsg = nil
        defer { busy = false }
        let ok = await app.startOAuthSignIn(
            haLocalUrl: app.config.haLocalUrl,
            haRemoteUrl: app.config.haRemoteUrl,
            homeName: app.config.homeName,
            oauthClientId: app.config.oauthClientId
        )
        if !ok {
            errorMsg = app.authError ?? "Sign-in was not completed."
        }
    }
}
