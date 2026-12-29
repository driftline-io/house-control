import SwiftUI
import UIKit
import HouseCore

/// Protocol semver read-only warning banner rendered at top of `ConsoleShell`.
struct ProtocolReadOnlyBannerView: View {
    @Environment(\.wcTokens) private var t
    let reason: String

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "exclamationmark.shield.fill")
                .foregroundStyle(t.amber)
            VStack(alignment: .leading, spacing: 2) {
                Text("HA Brain Read-Only Mode")
                    .font(WcFont.bodySmSemi)
                    .foregroundStyle(t.amber)
                Text(reason)
                    .font(WcFont.micro)
                    .foregroundStyle(t.ink)
                    .lineLimit(2)
            }
            Spacer()
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.amber.opacity(t.isDark ? 0.16 : 0.12)))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(t.amber.opacity(0.45), lineWidth: 1))
        .padding(.horizontal, 14)
        .padding(.vertical, 6)
    }
}

/// Compact 5-action command receipt tray with inline Undo / Dismiss.
struct CommandReceiptTrayView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    var body: some View {
        if !app.recentReceipts.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(app.recentReceipts) { r in
                        let col: Color = {
                            switch r.status {
                            case .confirmed: return t.accent2
                            case .failed: return t.alert
                            case .sending: return t.amber
                            }
                        }()
                        HStack(spacing: 6) {
                            Circle().fill(col).frame(width: 7, height: 7)
                            Text(r.label)
                                .font(WcFont.micro)
                                .foregroundStyle(t.dockInk)
                                .lineLimit(1)
                            if let undo = r.undoService {
                                Button("Undo") {
                                    Haptics.light()
                                    Task { try? await app.ha.callService(domain: r.domain, service: undo, entityId: r.entityId) }
                                    app.dismissReceipt(r.id)
                                }
                                .font(WcFont.micro)
                                .foregroundStyle(t.amber)
                                .buttonStyle(.plain)
                            }
                            Button {
                                app.dismissReceipt(r.id)
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.system(size: 9, weight: .bold))
                                    .foregroundStyle(t.dockInkMuted)
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(Capsule().fill(t.dockBg))
                        .overlay(Capsule().strokeBorder(col.opacity(0.4), lineWidth: 1))
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}

/// First-week readiness card with quick Bedtime Quiet Check launch.
struct FirstWeekChecklistCardView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    var body: some View {
        let hasAreas = !app.visibleAreas.isEmpty
        let hasSecurity = app.visibleEntities.values.contains { $0.domain == "lock" || $0.domain == "alarm_control_panel" }
        let hasEnergy = app.config.entities.pvPower.isBlank == false || app.config.entities.loadPower.isBlank == false
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Household Readiness", subtitle: "Quick daily checks for this home") {
                    WcChip("Bedtime Quiet", symbol: "moon.zzz.fill", active: true, activeColor: t.accent) {
                        app.showBedtimeQuietSheet = true
                    }
                }
                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    StatusBadge(text: hasAreas ? "Rooms ready" : "Add rooms", color: hasAreas ? t.accent2 : t.amber)
                    StatusBadge(text: hasSecurity ? "Security linked" : "No locks yet", color: hasSecurity ? t.accent2 : t.inkMuted)
                    StatusBadge(text: hasEnergy ? "Energy mapped" : "Map energy", color: hasEnergy ? t.accent2 : t.inkMuted)
                }
            }
        }
    }
}

/// Kids' Bedtime Quiet Check sheet using `BedtimeQuietCheckEngine` & `SettledStreakEngine`.
struct BedtimeQuietCheckSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var statusText: String?

    var body: some View {
        let areas = app.visibleAreas.map { BedtimeQuietCheckEngine.SimpleArea(id: $0.id, name: $0.name) }
        let lights = app.visibleEntities.values.filter { $0.domain == "light" }.map { l in
            let pct = Int((((l.double("brightness") ?? (l.isOn ? 255.0 : 0.0)) / 255.0) * 100.0).rounded())
            return BedtimeQuietCheckEngine.SimpleLight(id: l.id, name: l.name, areaId: app.haState.areaOf[l.id] ?? "", isOn: l.isOn, brightnessPct: pct)
        }
        let plan = BedtimeQuietCheckEngine.evaluate(areas: areas, lights: lights)

        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                VStack(alignment: .leading, spacing: 14) {
                    WcCard(padding: 18) {
                        VStack(alignment: .leading, spacing: 8) {
                            WcSectionHeader("Bedtime Quiet Check")
                            Text(plan.summary)
                                .font(WcFont.body)
                                .foregroundStyle(t.inkMuted)
                            if let statusText {
                                Text(statusText)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.accent2)
                            }
                        }
                    }

                    Button {
                        Haptics.medium()
                        Task {
                            for id in plan.dimLightIds {
                                try? await app.ha.callService(domain: "light", service: "turn_on", entityId: id, data: ["brightness_pct": .int(15)])
                            }
                            let allLocked = app.visibleEntities.values.filter { $0.domain == "lock" }.allSatisfy { $0.state == "locked" }
                            let prev = SettledStreakEngine.StreakState(
                                streakNights: UserDefaults.standard.integer(forKey: "settled_streak_nights"),
                                lastDateIso: UserDefaults.standard.string(forKey: "settled_streak_date") ?? ""
                            )
                            let next = SettledStreakEngine.recordNight(
                                prev: prev,
                                dateIso: AppState.isoDayFormatter.string(from: Date()),
                                allDoorsLocked: allLocked,
                                standbyClean: plan.awakeSleepingStreamers.isEmpty
                            )
                            UserDefaults.standard.set(next.streakNights, forKey: "settled_streak_nights")
                            UserDefaults.standard.set(next.lastDateIso, forKey: "settled_streak_date")
                            statusText = SettledStreakEngine.morningGreeting(next)?.0 ?? "Applied bedtime quiet mode."
                        }
                    } label: {
                        Text("Run Quiet Check")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 14)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.accent))
                    }
                    .buttonStyle(.plain)

                    Spacer()
                }
                .padding(16)
            }
            .navigationTitle("Bedtime Quiet")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Close") { dismiss() }
                }
            }
        }
    }
}

/// Printable / shareable Outage & Handover Sheet.
struct HandoverPacketSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var water = ""
    @State private var gas = ""
    @State private var breaker = ""
    @State private var contacts = ""
    @State private var lockTips = ""
    @State private var expires = ""
    @State private var status: String?

    private var config: HandoverPacketEngine.HandoverConfig {
        HandoverPacketEngine.HandoverConfig(
            homeName: app.config.homeName.isBlank ? "Home" : app.config.homeName,
            guestWifiSsid: app.config.entities.guestStay.wifiSsid,
            guestWifiPassword: app.config.entities.guestStay.wifiPassword,
            waterShutoff: water,
            gasShutoff: gas,
            breakerPanel: breaker,
            emergencyContacts: contacts,
            manualLockTips: lockTips,
            expiresAtIso: expires
        )
    }

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                Text("Printable fridge sheet for sitters, guests, or power outages.")
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.inkMuted)
                                sheetField("Water shutoff location", text: $water)
                                sheetField("Gas shutoff location", text: $gas)
                                sheetField("Breaker panel location", text: $breaker)
                                sheetField("Emergency contacts", text: $contacts)
                                sheetField("Manual lock / outage tips", text: $lockTips)
                                sheetField("Valid until (YYYY-MM-DD, optional)", text: $expires)
                                if let status {
                                    Text(status)
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.accent2)
                                }
                            }
                        }

                        WcFlowLayout(spacing: 8, lineSpacing: 8) {
                            WcChip("Copy Markdown", symbol: "doc.on.doc.fill") {
                                UIPasteboard.general.string = HandoverPacketEngine.buildMarkdown(config)
                                status = "Copied Markdown handover sheet."
                            }
                            ShareLink(item: HandoverPacketEngine.buildMarkdown(config)) {
                                HStack(spacing: 6) {
                                    Image(systemName: "square.and.arrow.up")
                                    Text("Share").font(WcFont.bodySmSemi)
                                }
                                .foregroundStyle(t.ink)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 9)
                                .background(Capsule().fill(t.sunken))
                                .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
                            }
                            WcChip("Print / PDF", symbol: "printer.fill", active: true, activeColor: t.accent) {
                                let html = HandoverPacketEngine.buildPrintableHtml(config)
                                let formatter = UIMarkupTextPrintFormatter(markupText: html)
                                let controller = UIPrintInteractionController.shared
                                let info = UIPrintInfo(dictionary: nil)
                                info.jobName = "House Handover Sheet"
                                controller.printInfo = info
                                controller.printFormatter = formatter
                                controller.present(animated: true, completionHandler: nil)
                                status = "Opened print preview."
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Handover Sheet")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }

    private func sheetField(_ title: String, text: Binding<String>) -> some View {
        TextField(title, text: text)
            .font(WcFont.body)
            .foregroundStyle(t.ink)
            .padding(10)
            .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(t.sunken))
            .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(t.border, lineWidth: 1))
    }
}

/// Per-host TLS SHA-256 Pin Inspector sheet.
struct TlsPinInspectorSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var hostPort = ""
    @State private var sha256 = ""

    var body: some View {
        let entries = app.tlsPins.values.sorted { $0.hostPort < $1.hostPort }
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Add Certificate Pin", subtitle: "Pin a self-signed LAN Home Assistant TLS certificate")
                                TextField("Host:Port (e.g. 192.168.1.10:8123)", text: $hostPort)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                    .padding(10)
                                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(t.sunken))
                                TextField("SHA-256 Hex Fingerprint", text: $sha256)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                    .padding(10)
                                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(t.sunken))
                                WcChip("Save Pin", symbol: "checkmark.shield.fill", active: true, activeColor: t.accent2) {
                                    app.saveTlsPin(hostPort: hostPort, sha256Hex: sha256)
                                    hostPort = ""
                                    sha256 = ""
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 8) {
                                WcSectionHeader("Saved Pins (\(entries.count))")
                                if entries.isEmpty {
                                    Text("No certificate pins saved yet.")
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.inkMuted)
                                } else {
                                    ForEach(entries, id: \.hostPort) { pin in
                                        HStack {
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(pin.hostPort).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                                Text(String(pin.sha256Hex.prefix(24)) + "…").font(WcFont.micro).foregroundStyle(t.inkDim)
                                            }
                                            Spacer()
                                            Button("Remove", role: .destructive) {
                                                app.removeTlsPin(hostPort: pin.hostPort)
                                            }
                                            .font(WcFont.micro)
                                        }
                                        .padding(8)
                                        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(t.sunken))
                                    }
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("TLS Certificate Pins")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

/// Live contrast & motion readability preview shown inside Settings → Appearance.
struct LiveReadabilityPreviewCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("LIVE READABILITY PREVIEW")
                .font(WcFont.micro)
                .foregroundStyle(t.inkDim)
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Kitchen · 22°C")
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.ink)
                    Text("Motion: \(app.config.motionLevel.capitalized) · \(t.highContrast ? "High Contrast" : "Standard")")
                        .font(WcFont.micro)
                        .foregroundStyle(t.inkMuted)
                }
                Spacer()
                StatusBadge(text: "OK", color: t.accent2)
                StatusBadge(text: "ALERT", color: t.alert)
            }
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))
        }
    }
}
