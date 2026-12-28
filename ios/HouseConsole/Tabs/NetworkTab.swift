import SwiftUI
import CoreImage.CIFilterBuiltins
import HouseCore

/// Dedicated Network Topology, WAN Throughput, Wi-Fi SSIDs, PoE & Clients tab matching Android `Network.kt`.
struct NetworkTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var clientSearch = ""
    @State private var selectedBand: RadioBand? = nil
    @State private var onlyOnlineClients = true
    @State private var guestClientsOnly = false
    @State private var confirmRestartNode: NetworkNode?
    @State private var confirmCyclePoe: PoePortControl?
    @State private var qrSsid: WifiSsid?

    private var snap: NetworkSnapshot {
        NetworkDiscovery.discover(entities: app.visibleEntities)
    }

    var body: some View {
        let net = snap
        let prefs = app.unitPrefs

        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if !net.hasAnything {
                    EmptyStateCard(
                        symbol: "network",
                        title: HouseStrings.localized("network.empty.title", fallback: "No network devices detected"),
                        message: "Add a router, mesh Wi-Fi, or device tracker integration in Home Assistant to view topology, Wi-Fi, and active clients."
                    )
                } else {
                    wanOverviewCard(net)
                    if !net.nodes.isEmpty {
                        nodesCard(net.nodes, prefs: prefs)
                    }
                    if !net.ssids.isEmpty {
                        ssidsCard(net.ssids)
                    }
                    if !net.poePorts.isEmpty {
                        poeCard(net.poePorts)
                    }
                    if !net.clients.isEmpty {
                        clientsCard(net)
                    }
                    if !net.firewallRules.isEmpty {
                        firewallCard(net.firewallRules)
                    }
                }
            }
            .padding(16)
            .frame(maxWidth: 980)
            .frame(maxWidth: .infinity)
        }
        .confirmationDialog(
            confirmRestartNode.map { "Restart \($0.name)?" } ?? "",
            isPresented: Binding(get: { confirmRestartNode != nil }, set: { if !$0 { confirmRestartNode = nil } }),
            titleVisibility: .visible
        ) {
            if let node = confirmRestartNode, let btn = node.restartButton {
                Button("Restart \(node.name)", role: .destructive) {
                    app.pressButton(btn.id)
                    app.showToast("Restarting \(node.name)…")
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog(
            confirmCyclePoe.map { "Power Cycle PoE Port \($0.label)?" } ?? "",
            isPresented: Binding(get: { confirmCyclePoe != nil }, set: { if !$0 { confirmCyclePoe = nil } }),
            titleVisibility: .visible
        ) {
            if let port = confirmCyclePoe, let btn = port.powerCycleButton {
                Button("Power Cycle", role: .destructive) {
                    app.pressButton(btn.id)
                    app.showToast("Power cycling \(port.label)…")
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .sheet(item: $qrSsid) { ssid in
            WifiQrModal(ssid: ssid)
                .environment(app)
                .environment(\.wcTokens, t)
        }
    }

    // MARK: - WAN & Overview

    @ViewBuilder
    private func wanOverviewCard(_ net: NetworkSnapshot) -> some View {
        let internetBadge: (String, Color) = {
            if let ok = net.internetOk {
                return ok ? ("INTERNET ONLINE", t.accent2) : ("INTERNET DOWN", t.alert)
            }
            return ("\(net.onlineNodes)/\(max(net.nodes.count, 1)) NODES", t.accent)
        }()

        WcCard(padding: 18, activeTint: net.internetOk == false ? t.alert : t.accent) {
            VStack(alignment: .leading, spacing: 14) {
                WcSectionHeader("Network & WAN", subtitle: net.throughput.sourceLabel.isEmpty ? "\(net.onlineClients) connected clients" : net.throughput.sourceLabel) {
                    HStack(spacing: 8) {
                        WcChip(
                            app.config.redactHardwareIds ? "IDs Hidden" : "Hide IDs",
                            symbol: app.config.redactHardwareIds ? "eye.slash.fill" : "eye.slash",
                            active: app.config.redactHardwareIds,
                            activeColor: t.amber
                        ) {
                            app.setRedactHardwareIds(!app.config.redactHardwareIds)
                        }
                        .fixedSize(horizontal: true, vertical: false)
                        StatusBadge(text: internetBadge.0, color: internetBadge.1)
                    }
                }

                let tp = net.throughput
                HStack(spacing: 10) {
                    metricTile(
                        title: tp.isLiveRate ? "Live Download" : "Download",
                        value: (tp.downloadMbps ?? tp.speedtestDownMbps).map { formatMbps($0) } ?? "—",
                        tint: t.accent2
                    )
                    metricTile(
                        title: tp.isLiveRate ? "Live Upload" : "Upload",
                        value: (tp.uploadMbps ?? tp.speedtestUpMbps).map { formatMbps($0) } ?? "—",
                        tint: t.accent
                    )
                    metricTile(
                        title: "Clients Online",
                        value: "\(net.onlineClients)",
                        tint: t.ink
                    )
                }

                if !net.wanMetrics.isEmpty {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 120), spacing: 8)], spacing: 8) {
                        ForEach(net.wanMetrics) { m in
                            HStack {
                                Text(m.label)
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkDim)
                                Spacer()
                                Text("\(m.value)\(m.unit.isEmpty ? "" : " \(m.unit)")")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(m.healthy == false ? t.alert : t.ink)
                            }
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(t.sunken))
                        }
                    }
                }

                if !net.bandCounts.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(net.bandCounts, id: \.0.rawValue) { band, count in
                                WcChip("\(band.rawValue) (\(count))", active: selectedBand == band) {
                                    selectedBand = (selectedBand == band) ? nil : band
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Infrastructure Nodes

    @ViewBuilder
    private func nodesCard(_ nodes: [NetworkNode], prefs: ResolvedUnitPrefs) -> some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Hardware Topology", subtitle: "\(nodes.filter(\.online).count) of \(nodes.count) online")
                ForEach(nodes) { node in
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 10) {
                            Circle()
                                .fill(node.online ? t.accent2 : t.alert)
                                .frame(width: 9, height: 9)
                            VStack(alignment: .leading, spacing: 2) {
                                HStack(spacing: 6) {
                                    Text(node.name)
                                        .font(WcFont.bodyMedium)
                                        .foregroundStyle(t.ink)
                                    StatusBadge(text: node.kind.label.uppercased(), color: t.accent)
                                    if let upd = node.updateEntity, upd.isOn {
                                        StatusBadge(text: "UPDATE", color: t.amber)
                                    }
                                }
                                let maskedNodeIp = HardwareIdRedactor.maskIp(node.ip, redact: app.config.redactHardwareIds).nilIfBlank
                                let sub = [
                                    maskedNodeIp,
                                    (node.clientCount ?? (node.trackedClientCount > 0 ? node.trackedClientCount : nil)).map { "\($0) clients" },
                                    node.rxMbps.map { "↓ \(formatMbps($0))" },
                                ].compactMap { $0 }.joined(separator: " · ")
                                if !sub.isEmpty {
                                    Text(sub)
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.inkMuted)
                                }
                            }
                            Spacer()
                            if let led = node.ledLight {
                                Button {
                                    app.toggleEntity(led)
                                } label: {
                                    Image(systemName: led.isOn ? "lightbulb.fill" : "lightbulb")
                                        .font(.system(size: 16))
                                        .foregroundStyle(led.isOn ? t.amber : t.inkDim)
                                }
                                .buttonStyle(.plain)
                            }
                            if node.restartButton != nil {
                                Button {
                                    confirmRestartNode = node
                                } label: {
                                    Image(systemName: "arrow.clockwise.circle")
                                        .font(.system(size: 18))
                                        .foregroundStyle(t.inkMuted)
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        if node.cpuPct != nil || node.memPct != nil || !node.temperatures.isEmpty {
                            HStack(spacing: 12) {
                                if let cpu = node.cpuPct {
                                    Text("CPU \(Int(cpu.rounded()))%")
                                        .font(WcFont.micro)
                                        .foregroundStyle(cpu >= 85 ? t.alert : t.inkMuted)
                                }
                                if let mem = node.memPct {
                                    Text("MEM \(Int(mem.rounded()))%")
                                        .font(WcFont.micro)
                                        .foregroundStyle(mem >= 90 ? t.alert : t.inkMuted)
                                }
                                ForEach(Array(node.temperatures.prefix(2).enumerated()), id: \.offset) { _, temp in
                                    let disp = HouseUnits.formatCanonicalTempC(temp.celsius, prefs: prefs, decimals: 0)
                                    Text("\(temp.label) \(disp)")
                                        .font(WcFont.micro)
                                        .foregroundStyle(temp.celsius >= 78 ? t.alert : t.inkMuted)
                                }
                            }
                        }
                    }
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                }
            }
        }
    }

    // MARK: - Wi-Fi SSIDs

    @ViewBuilder
    private func ssidsCard(_ ssids: [WifiSsid]) -> some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Wi-Fi Networks")
                ForEach(ssids) { ssid in
                    HStack(spacing: 10) {
                        Image(systemName: "wifi")
                            .foregroundStyle(ssid.enabledSwitch?.isOn == false ? t.inkDim : t.accent2)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(ssid.name)
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            if let c = ssid.clients {
                                Text("\(c) connected")
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkMuted)
                            }
                        }
                        Spacer()
                        if ssid.qrImageEntity != nil || !app.config.entities.guestStay.wifiSsid.isEmpty {
                            WcChip("QR", symbol: "qrcode") {
                                qrSsid = ssid
                            }
                        }
                        if let sw = ssid.enabledSwitch {
                            Toggle("", isOn: Binding(
                                get: { sw.isOn },
                                set: { _ in app.toggleEntity(sw) }
                            ))
                            .labelsHidden()
                            .tint(t.accent2)
                        }
                    }
                    .padding(.vertical, 4)
                }
            }
        }
    }

    // MARK: - PoE Ports

    @ViewBuilder
    private func poeCard(_ ports: [PoePortControl]) -> some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("PoE Ports", subtitle: "\(ports.count) ports")
                ForEach(ports) { port in
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(port.label)
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                            Text([port.deviceName, port.powerWatts.map { String(format: "%.1f W", $0) }].compactMap { $0.isEmpty ? nil : $0 }.joined(separator: " · "))
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                        if let sw = port.poeSwitch {
                            Toggle("", isOn: Binding(
                                get: { sw.isOn },
                                set: { _ in app.toggleEntity(sw) }
                            ))
                            .labelsHidden()
                            .tint(t.accent2)
                        }
                        if port.powerCycleButton != nil {
                            WcChip("Cycle", symbol: "bolt.trianglebadge.exclamationmark") {
                                confirmCyclePoe = port
                            }
                        }
                    }
                    .padding(.vertical, 4)
                }
            }
        }
    }

    // MARK: - Clients & Top Talkers

    @ViewBuilder
    private func clientsCard(_ net: NetworkSnapshot) -> some View {
        let query = clientSearch.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let filtered = net.clients.filter { c in
            if onlyOnlineClients && !c.online { return false }
            if guestClientsOnly && !c.isGuest { return false }
            if let band = selectedBand, c.radioBand != band { return false }
            if query.isEmpty { return true }
            return c.name.lowercased().contains(query)
                || (c.ip?.lowercased().contains(query) ?? false)
                || (c.vendor?.lowercased().contains(query) ?? false)
                || (c.essid?.lowercased().contains(query) ?? false)
        }

        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Connected Clients", subtitle: "Showing \(min(filtered.count, 50)) of \(filtered.count)")

                TextField("Search device, IP, SSID, vendor…", text: $clientSearch)
                    .font(WcFont.bodySm)
                    .foregroundStyle(t.ink)
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    WcChip("Online Only", active: onlyOnlineClients) {
                        onlyOnlineClients.toggle()
                    }
                    WcChip("Guest Only", active: guestClientsOnly, activeColor: t.amber) {
                        guestClientsOnly.toggle()
                    }
                    if selectedBand != nil {
                        WcChip("Clear Band Filter", symbol: "xmark") {
                            selectedBand = nil
                        }
                    }
                }

                if !net.topTalkers.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("TOP TALKERS")
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkDim)
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(net.topTalkers.prefix(6)) { top in
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(top.name)
                                            .font(WcFont.bodySmSemi)
                                            .foregroundStyle(t.ink)
                                            .lineLimit(1)
                                        Text("↓ \(formatMbps(top.rxMbps ?? 0)) · ↑ \(formatMbps(top.txMbps ?? 0))")
                                            .font(WcFont.micro)
                                            .foregroundStyle(t.accent2)
                                    }
                                    .padding(10)
                                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(t.sunken))
                                }
                            }
                        }
                    }
                }

                ForEach(Array(filtered.prefix(50))) { client in
                    HStack(spacing: 10) {
                        Circle()
                            .fill(client.online ? t.accent2 : t.inkDim)
                            .frame(width: 7, height: 7)
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(client.name)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                                if client.isGuest {
                                    StatusBadge(text: "GUEST", color: t.amber)
                                }
                            }
                            let maskedIp = HardwareIdRedactor.maskIp(client.ip, redact: app.config.redactHardwareIds).nilIfBlank
                            let sub = [
                                maskedIp,
                                client.apName ?? client.essid,
                                client.radioBand.rawValue,
                            ].compactMap { $0 }.joined(separator: " · ")
                            Text(sub)
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkMuted)
                                .lineLimit(1)
                        }
                        Spacer()
                        if client.totalLiveMbps >= 0.05 {
                            Text(formatMbps(client.totalLiveMbps))
                                .font(WcFont.micro)
                                .foregroundStyle(t.accent)
                        }
                    }
                    .padding(.vertical, 3)
                }
            }
        }
    }

    // MARK: - Firewall Rules

    @ViewBuilder
    private func firewallCard(_ rules: [Entity]) -> some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Firewall & Traffic Rules")
                ForEach(rules) { rule in
                    HStack {
                        Text(rule.name)
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                        Spacer()
                        Toggle("", isOn: Binding(
                            get: { rule.isOn },
                            set: { _ in app.toggleEntity(rule) }
                        ))
                        .labelsHidden()
                        .tint(t.accent)
                    }
                    .padding(.vertical, 2)
                }
            }
        }
    }

    // MARK: - Helpers

    private func metricTile(title: String, value: String, tint: Color) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(title.uppercased())
                .font(WcFont.micro)
                .foregroundStyle(t.inkDim)
                .lineLimit(1)
            Text(value)
                .font(WcFont.headlineSm)
                .foregroundStyle(tint)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
    }

    private func formatMbps(_ v: Double) -> String {
        v >= 10.0 ? String(format: "%.0f Mbps", v) : String(format: "%.2f Mbps", v)
    }
}

private struct WifiQrModal: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let ssid: WifiSsid
    @State private var haImage: UIImage?
    @State private var revealedGuestQr = false

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                VStack(spacing: 16) {
                    Text(ssid.name)
                        .font(WcFont.title)
                        .foregroundStyle(t.ink)

                    if let haImage {
                        Image(uiImage: haImage)
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 240, height: 240)
                            .padding(14)
                            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(.white))
                    } else if let guestSsid = Optional(app.config.entities.guestStay.wifiSsid).filter({ !$0.isBlank }),
                              ssid.name.caseInsensitiveCompare(guestSsid) == .orderedSame,
                              app.haState.isAdmin,
                              !app.isRestrictedSession {
                        if revealedGuestQr,
                           let fallback = makeWifiQr(HousingModesEngine.buildWifiQrString(
                               ssid: ssid.name,
                               password: app.config.entities.guestStay.wifiPassword
                           )) {
                            Image(uiImage: fallback)
                                .interpolation(.none)
                                .resizable()
                                .scaledToFit()
                                .frame(width: 240, height: 240)
                                .padding(14)
                                .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(.white))
                            WcChip("Hide Guest QR", symbol: "eye.slash") {
                                revealedGuestQr = false
                            }
                        } else {
                            VStack(spacing: 10) {
                                Text("Guest Wi-Fi credentials are masked until revealed by an admin.")
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.inkMuted)
                                    .multilineTextAlignment(.center)
                                WcChip("Reveal Guest Wi-Fi QR", symbol: "qrcode", active: true) {
                                    revealedGuestQr = true
                                }
                            }
                        }
                    } else {
                        Text("QR code is unavailable until configured in Home Assistant.")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                            .multilineTextAlignment(.center)
                    }
                }
                .padding(24)
            }
            .navigationTitle("Wi-Fi QR")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                }
            }
            .task {
                if let path = ssid.qrImageEntity?.str("entity_picture"),
                   let data = try? await app.ha.proxyImage(path: path),
                   let img = UIImage(data: data) {
                    haImage = img
                }
            }
        }
    }

    private func makeWifiQr(_ payload: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(payload.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 10, y: 10))
        guard let cg = CIContext().createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}
