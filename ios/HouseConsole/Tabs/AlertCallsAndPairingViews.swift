import CoreImage.CIFilterBuiltins
import HouseCore
import SwiftUI
import UIKit

/// Shared TLS-pinned pairing redemption helper used by both `QrDevicePairingSheet` and `SetupWizardView`.
enum QrDevicePairingHelper {
    static func redeem(
        parsed: AlertCallsAndPairing.ParsedPairingURI,
        deviceName: String,
        tlsPinStore: TlsPinStore
    ) async throws -> (token: String, homeName: String) {
        guard let url = URL(string: "\(parsed.baseURL)/api/house_control/pair") else {
            throw URLError(.badURL)
        }
        let body = try JSONSerialization.data(withJSONObject: ["code": parsed.code, "name": deviceName])
        let http = URLSessionHTTPTransport(tlsPinStore: tlsPinStore)
        let resp = try await http.send(
            HAHTTPRequest(url: url, method: "POST", headers: ["Content-Type": "application/json"], body: body)
        )
        guard resp.isSuccessful,
              let obj = try? JSONSerialization.jsonObject(with: resp.data) as? [String: Any],
              let tok = obj["access_token"] as? String, !tok.isEmpty else {
            throw NSError(domain: "HousePairing", code: resp.statusCode, userInfo: [NSLocalizedDescriptionKey: "Pairing rejected by Home Assistant."])
        }
        return (token: tok, homeName: (obj["home_name"] as? String) ?? "")
    }
}

/// Full SwiftUI parity sheets for v0.28+ Alert Calls and one-time QR Device Pairing.
struct AlertCallsSettingsSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var statusText: String?
    @State private var busy = false

    private var presets: [HouseV28ParityModels.AlertCallRuleSummary] {
        HouseV28ParityModels.alertRuleSummaries()
    }

    var body: some View {
        NavigationStack {
            List {
                Section("Alert Call Presets") {
                    ForEach(presets) { p in
                        HStack(spacing: 12) {
                            Image(systemName: p.broadcast ? "bell.and.waves.left.and.right.fill" : "bell.fill")
                                .foregroundStyle(p.broadcast ? Color(hex: 0xF2AE30) : t.accent)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(p.title).font(WcFont.bodyMedium).foregroundStyle(t.ink)
                                Text("\(p.broadcast ? "Broadcast" : "Focused") · \(p.audioOutput.capitalized)")
                                    .font(WcFont.micro).foregroundStyle(t.inkMuted)
                            }
                            Spacer()
                            Button("Test") {
                                Task { await triggerTestAlert(presetId: p.id, title: p.title) }
                            }
                            .buttonStyle(.bordered)
                            .disabled(busy)
                        }
                    }
                }
                if let statusText {
                    Section { Text(statusText).font(WcFont.bodySm).foregroundStyle(t.inkMuted) }
                }
            }
            .navigationTitle("Alert Calls")
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } } }
        }
    }

    private func triggerTestAlert(presetId: String, title: String) async {
        busy = true; defer { busy = false }
        do {
            _ = try await app.ha.call("house_control/alert_start", extra: [
                "preset": .string(presetId),
                "title": .string("Test · \(title)"),
                "body": .string("Verification alert from iOS console."),
            ])
            statusText = "Sent test alert for \(title)."
        } catch {
            statusText = "Alert call unavailable: \(error.localizedDescription)"
        }
    }
}

struct QrDevicePairingSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var selectedUserId = ""
    @State private var useLocalUrl = true
    @State private var pairingUri: String?
    @State private var pairingCode: String?
    @State private var pairedDevices: [(id: String, name: String, platform: String)] = []
    @State private var statusText: String?
    @State private var joinLink = ""
    @State private var busy = false

    var body: some View {
        NavigationStack {
            List {
                if app.haState.isAdmin {
                    Section("Issue 10-Min QR Pairing Code") {
                        Picker("URL Scope", selection: $useLocalUrl) {
                            Text("Local / VPN").tag(true)
                            Text("Remote HTTPS").tag(false)
                        }
                        .pickerStyle(.segmented)

                        Button(busy ? "Creating…" : "Generate Pairing QR") {
                            Task { await createPairingCode() }
                        }
                        .disabled(busy)

                        if let uri = pairingUri, let code = pairingCode {
                            VStack(spacing: 10) {
                                if let qr = renderQrImage(from: uri) {
                                    Image(uiImage: qr).interpolation(.none).resizable()
                                        .frame(width: 170, height: 170).padding(10)
                                        .background(Color.white).clipShape(RoundedRectangle(cornerRadius: 12))
                                }
                                Text(code).font(.system(size: 13, weight: .semibold, design: .monospaced)).foregroundStyle(t.ink)
                                Button("Copy Pairing Link") {
                                    UIPasteboard.general.setItems([[UIPasteboard.typeAutomatic: uri]], options: [.localOnly: true])
                                    statusText = "Pairing link copied."
                                }
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }

                    Section("Paired Devices (\(pairedDevices.count))") {
                        if pairedDevices.isEmpty {
                            Text("No paired devices listed.").font(WcFont.bodySm).foregroundStyle(t.inkMuted)
                        } else {
                            ForEach(pairedDevices, id: \.id) { dev in
                                HStack {
                                    VStack(alignment: .leading) {
                                        Text(dev.name).font(WcFont.bodyMedium)
                                        Text(dev.platform.capitalized).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                    }
                                    Spacer()
                                    Button("Revoke", role: .destructive) { Task { await revokeDevice(dev.id) } }
                                }
                            }
                        }
                    }
                }

                Section("Join with Pairing Link") {
                    TextField("housecontrol://pair?url=…&code=…", text: $joinLink)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    Button("Redeem Link") { Task { await redeemLink() } }
                        .disabled(busy || joinLink.trimmingCharacters(in: .whitespaces).isEmpty)
                }

                if let statusText { Section { Text(statusText).font(WcFont.bodySm).foregroundStyle(t.inkMuted) } }
            }
            .navigationTitle("QR Device Pairing")
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } } }
            .task { await loadDevices() }
        }
    }

    private func renderQrImage(from text: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        guard let cg = CIContext().createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cg)
    }

    private func loadDevices() async {
        guard app.haState.isAdmin else { return }
        if selectedUserId.isEmpty { selectedUserId = app.haState.currentUser?.id ?? "" }
        guard let res = try? await app.ha.call("house_control/pairing_list_devices"),
              let arr = res["devices"]?.arrayValue else { return }
        pairedDevices = arr.compactMap { el in
            guard let id = el["device_id"]?.stringValue else { return nil }
            return (id: id, name: el["name"]?.stringValue ?? id, platform: el["platform"]?.stringValue ?? "device")
        }
    }

    private func createPairingCode() async {
        let base = (useLocalUrl ? app.config.haLocalUrl : app.config.haRemoteUrl).trimmingCharacters(in: .whitespaces)
        guard !base.isEmpty else { statusText = "Configure a server URL first."; return }
        busy = true; defer { busy = false }
        do {
            let uid = selectedUserId.isEmpty ? (app.haState.currentUser?.id ?? "") : selectedUserId
            let res = try await app.ha.call("house_control/pairing_create", extra: [
                "user_id": .string(uid),
                "base_url": .string(base),
            ])
            pairingCode = res["code"]?.stringValue
            pairingUri = res["deep_link"]?.stringValue ?? pairingCode.map { "housecontrol://pair?url=\(base)&code=\($0)" }
            statusText = "QR code ready (valid 10 min)."
        } catch {
            statusText = "Could not create pairing code: \(error.localizedDescription)"
        }
    }

    private func revokeDevice(_ id: String) async {
        _ = try? await app.ha.call("house_control/pairing_revoke_device", extra: ["device_id": .string(id)])
        await loadDevices()
    }

    private func redeemLink() async {
        guard let parsed = HouseV28ParityModels.parsePairingUri(joinLink) else {
            statusText = "Invalid housecontrol://pair link."
            return
        }
        busy = true; defer { busy = false }
        do {
            let result = try await QrDevicePairingHelper.redeem(
                parsed: parsed,
                deviceName: UIDevice.current.name,
                tlsPinStore: app.tlsPinStore
            )
            let isRem = parsed.baseURL.lowercased().hasPrefix("https://")
            await app.saveLongLivedLogin(
                haLocalUrl: isRem ? app.config.haLocalUrl : parsed.baseURL,
                haRemoteUrl: isRem ? parsed.baseURL : app.config.haRemoteUrl,
                homeName: result.homeName,
                token: result.token,
                markSetupComplete: true
            )
            statusText = "Paired successfully."
            dismiss()
        } catch {
            statusText = error.localizedDescription
        }
    }
}
