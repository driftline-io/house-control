import SwiftUI
import HouseCore

/// On-demand foreground BLE "Hotter / Colder" Proximity Radar sheet (#17).
struct BleProximitySheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.houseMotionLevel) private var motionLevel
    @Environment(\.dismiss) private var dismiss

    let initialTargetName: String

    @State private var scanner = BleProximityScanner()
    @State private var queryFilter: String = ""

    private var proxyHint: String? {
        let selName = scanner.discovered.first(where: { $0.id == scanner.selectedId })?.name ?? initialTargetName
        let selMac = scanner.discovered.first(where: { $0.id == scanner.selectedId })?.id.uuidString
        return BleProximityTracker.resolveHaBtProxyRoom(
            entities: app.haState.entities,
            targetName: selName,
            targetMac: selMac
        )
    }

    private var zoneColor: Color {
        switch scanner.reading.zone {
        case .rightHere: return t.accent2
        case .hot: return t.alert
        case .warm: return t.amber
        case .cool: return t.accent
        case .cold, .stale: return t.inkMuted
        }
    }

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        if let issue = scanner.authorizationIssue {
                            WcCard(padding: 16, activeTint: t.amber) {
                                Text(issue).font(WcFont.bodySm).foregroundStyle(t.ink)
                            }
                        }

                        if let proxyHint {
                            WcCard(padding: 14, activeTint: t.accent2) {
                                HStack(spacing: 10) {
                                    Image(systemName: "sensor.tag.radiowaves.forward.fill")
                                        .foregroundStyle(t.accent2)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("HA Bluetooth Proxy")
                                            .font(WcFont.micro)
                                            .foregroundStyle(t.inkMuted)
                                        Text(proxyHint)
                                            .font(WcFont.bodySmSemi)
                                            .foregroundStyle(t.ink)
                                    }
                                    Spacer()
                                }
                            }
                        }

                        // Warmth Radar Gauge
                        WcCard(padding: 20, activeTint: scanner.selectedId == nil ? nil : zoneColor) {
                            VStack(spacing: 14) {
                                ZStack {
                                    let str = scanner.reading.normalizedStrength
                                    Circle()
                                        .strokeBorder(zoneColor.opacity(motionLevel == .still ? 0.25 : 0.16), lineWidth: 2)
                                        .frame(width: 148, height: 148)
                                    Circle()
                                        .strokeBorder(zoneColor.opacity(0.32), lineWidth: 2)
                                        .frame(width: CGFloat(74 + str * 62), height: CGFloat(74 + str * 62))
                                        .animation(motionLevel == .full ? .easeOut(duration: 0.25) : nil, value: str)
                                    Circle()
                                        .fill(zoneColor.opacity(0.18))
                                        .frame(width: 78, height: 78)
                                    Image(systemName: "dot.radiowaves.left.and.right")
                                        .font(.system(size: 28, weight: .semibold))
                                        .foregroundStyle(zoneColor)
                                }

                                Text(scanner.selectedId == nil ? "Pick a Nearby Device" : scanner.reading.zone.rawValue)
                                    .font(WcFont.headlineSm)
                                    .foregroundStyle(t.ink)

                                Text(scanner.selectedId == nil
                                     ? (scanner.scanning ? "Scanning Bluetooth signals while open…" : "Tap Start Radar to scan")
                                     : "\(scanner.reading.zone.distanceHint) · \(scanner.reading.smoothedRssi.map { "\(Int($0.rounded())) dBm" } ?? "—")\(scanner.connectedActiveRssi ? " · Live GATT" : "")")
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.inkMuted)

                                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                                    WcChip(
                                        scanner.audioEnabled ? "Audio + Haptics On" : "Muted",
                                        symbol: scanner.audioEnabled ? "speaker.wave.2.fill" : "speaker.slash.fill",
                                        active: scanner.audioEnabled,
                                        activeColor: zoneColor
                                    ) {
                                        scanner.audioEnabled.toggle()
                                    }
                                    if scanner.selectedId != nil {
                                        WcChip("Clear Selection") {
                                            scanner.selectedId = nil
                                            scanner.reading = BleReadingState()
                                        }
                                    }
                                }
                            }
                            .frame(maxWidth: .infinity)
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Nearby Bluetooth Devices", subtitle: "\(scanner.discovered.count) seen")
                                TextField("Filter by device name…", text: $queryFilter)
                                    .textFieldStyle(.roundedBorder)

                                let q = queryFilter.trimmingCharacters(in: .whitespacesAndNewlines)
                                let rows = q.isEmpty
                                    ? scanner.discovered
                                    : scanner.discovered.filter { $0.name.localizedCaseInsensitiveContains(q) }

                                if rows.isEmpty {
                                    Text(scanner.scanning ? "Listening for advertisements nearby…" : "No matching devices visible right now.")
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.inkMuted)
                                } else {
                                    ForEach(rows) { dev in
                                        let sel = scanner.selectedId == dev.id
                                        let idStr = HardwareIdRedactor.maskMac(dev.id.uuidString, redact: app.config.redactHardwareIds)
                                        Button {
                                            scanner.select(dev)
                                        } label: {
                                            HStack {
                                                Image(systemName: sel ? "checkmark.circle.fill" : "antenna.radiowaves.left.and.right")
                                                    .foregroundStyle(sel ? zoneColor : t.accent)
                                                VStack(alignment: .leading, spacing: 2) {
                                                    Text(dev.name).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                                    Text("\(idStr)\(dev.connectable ? " · Connectable" : "")")
                                                        .font(WcFont.micro)
                                                        .foregroundStyle(t.inkMuted)
                                                }
                                                Spacer()
                                                Text("\(dev.rawRssi) dBm")
                                                    .font(WcFont.bodySmSemi)
                                                    .foregroundStyle(sel ? zoneColor : t.ink)
                                            }
                                            .padding(10)
                                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(sel ? zoneColor.opacity(0.14) : t.sunken))
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle(initialTargetName.isEmpty ? "Find Device Nearby" : "Find \(initialTargetName)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .onAppear {
                queryFilter = initialTargetName
                scanner.start(filterHint: initialTargetName)
            }
            .onDisappear {
                scanner.stop()
            }
        }
    }
}
