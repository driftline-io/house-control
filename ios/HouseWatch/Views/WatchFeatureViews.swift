import SwiftUI
import WatchKit
import HouseCore

// MARK: - EV / Car Controls

struct WatchVehicleView: View {
    @Environment(WatchAppModel.self) private var model
    @State private var selectedIdx = 0

    var body: some View {
        let vehicles = model.vehicles
        let ev = vehicles.indices.contains(selectedIdx) ? vehicles[selectedIdx] : vehicles.first

        ScrollView {
            VStack(spacing: 10) {
                if let ev {
                    if vehicles.count > 1 {
                        Picker("Vehicle", selection: $selectedIdx) {
                            ForEach(Array(vehicles.enumerated()), id: \.offset) { idx, v in
                                Text(v.name).tag(idx)
                            }
                        }
                        .pickerStyle(.navigationLink)
                    }

                    // OLED Battery Arc
                    let pct = min(max((ev.batteryPct ?? 0.0) / 100.0, 0.0), 1.0)
                    let tint: Color = ev.stateLabel == "Charging" ? .green : (pct <= 0.2 ? .red : .cyan)
                    ZStack {
                        Circle()
                            .trim(from: 0, to: 0.75)
                            .stroke(Color(white: 0.18), style: StrokeStyle(lineWidth: 9, lineCap: .round))
                            .rotationEffect(.degrees(135))
                        Circle()
                            .trim(from: 0, to: 0.75 * pct)
                            .stroke(tint, style: StrokeStyle(lineWidth: 9, lineCap: .round))
                            .rotationEffect(.degrees(135))
                            .animation(.spring(response: 0.42, dampingFraction: 0.88), value: pct)
                        VStack(spacing: 2) {
                            Text(ev.batteryPct.map { "\(Int($0.rounded()))%" } ?? "—")
                                .font(.system(size: 26, weight: .bold, design: .rounded).monospacedDigit())
                            if let rng = ev.rangeKm {
                                let rKm = HouseUnits.distanceToKm(rng, unit: ev.rangeUnit, haDefaultIsMiles: model.unitPrefs.isImperialDistance && ev.rangeUnit.isEmpty)
                                Text(HouseUnits.formatDistanceKm(rKm, imperial: model.unitPrefs.isImperialDistance))
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                            Text(evDetail(ev))
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundStyle(tint)
                        }
                    }
                    .frame(width: 118, height: 118)

                    // 1-Tap Controls: Climate, Charge Port, Wake
                    HStack(spacing: 12) {
                        if let cid = ev.climateEntityId {
                            let on = ev.climateOn == true
                            evActionButton(
                                label: on ? "AC On" : "Climate",
                                symbol: "snowflake",
                                tint: on ? .cyan : .secondary,
                                active: on
                            ) {
                                WKInterfaceDevice.current().play(.click)
                                model.callService(
                                    domain: "climate",
                                    service: on ? "turn_off" : "turn_on",
                                    entityIds: [cid],
                                    successToast: on ? "Climate off" : "Climate on"
                                )
                            }
                        }
                        if let pid = ev.chargePortEntityId {
                            let portDomain = pid.split(separator: ".").first.map(String.init) ?? ""
                            if portDomain == "lock" || portDomain == "cover" {
                                WatchHoldToConfirmCircle(label: "Port", systemImage: "bolt.car.fill") {
                                    triggerAuxiliary(pid, toast: "Charge port")
                                }
                            } else {
                                evActionButton(label: "Port", symbol: "bolt.car.fill", tint: .green) {
                                    WKInterfaceDevice.current().play(.click)
                                    triggerAuxiliary(pid, toast: "Charge port")
                                }
                            }
                        }
                        if let wid = ev.wakeEntityId {
                            evActionButton(label: "Wake", symbol: "power", tint: .yellow) {
                                WKInterfaceDevice.current().play(.click)
                                triggerAuxiliary(wid, toast: "Waking \(ev.name)")
                            }
                        }
                    }

                    // Lock / Hold-to-Confirm Unlock
                    if let lid = ev.lockEntityId {
                        if ev.locked == true {
                            WatchHoldToConfirmRow(
                                title: "Unlock \(ev.name)",
                                subtitle: "Locked · Hold to unlock",
                                systemImage: "lock.fill",
                                tint: .green
                            ) {
                                model.callService(
                                    domain: "lock",
                                    service: "unlock",
                                    entityIds: [lid],
                                    successToast: "Unlocked \(ev.name)"
                                )
                            }
                        } else {
                            Button {
                                WKInterfaceDevice.current().play(.click)
                                model.callService(
                                    domain: "lock",
                                    service: "lock",
                                    entityIds: [lid],
                                    successToast: "Locked \(ev.name)"
                                )
                            } label: {
                                Label("Lock \(ev.name)", systemImage: "lock.open.fill")
                                    .foregroundStyle(.red)
                            }
                        }
                    }

                    // Hold-to-Confirm Frunk & Trunk
                    if ev.frunkEntityId != nil || ev.trunkEntityId != nil {
                        HStack(spacing: 20) {
                            if let fid = ev.frunkEntityId {
                                WatchHoldToConfirmCircle(label: "Frunk", systemImage: "car.top.door.front.left.open") {
                                    triggerAuxiliary(fid, toast: "Frunk triggered")
                                }
                            }
                            if let tid = ev.trunkEntityId {
                                WatchHoldToConfirmCircle(label: "Trunk", systemImage: "car.top.door.rear.right.open") {
                                    triggerAuxiliary(tid, toast: "Trunk triggered")
                                }
                            }
                        }
                        .padding(.top, 2)
                    }
                } else {
                    Text("No EV configured")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .padding(.horizontal, 4)
        }
        .navigationTitle(ev?.name ?? "Vehicle")
    }

    private func evDetail(_ ev: WatchEvCardModel) -> String {
        if ev.stateLabel == "Driving", let spd = ev.speedKmh {
            return HouseUnits.formatSpeedKmh(spd, imperial: model.unitPrefs.isImperialDistance)
        }
        if ev.stateLabel == "Charging", let kw = ev.chargeKw {
            return "+\(EnergySnapshot.formatPowerKw(kw))"
        }
        if let inside = ev.insideTempC {
            return "Cabin \(Int(inside.rounded()))°"
        }
        return ev.stateLabel
    }

    private func triggerAuxiliary(_ id: String, toast: String) {
        let domain = id.split(separator: ".").first.map(String.init) ?? "button"
        let service: String = {
            switch domain {
            case "button": return "press"
            case "cover", "switch": return "toggle"
            case "lock": return "unlock"
            default: return "turn_on"
            }
        }()
        model.callService(domain: domain, service: service, entityIds: [id], successToast: toast)
    }

    private func evActionButton(
        label: String,
        symbol: String,
        tint: Color,
        active: Bool = false,
        action: @escaping () -> Void
    ) -> some View {
        VStack(spacing: 3) {
            Button(action: action) {
                Image(systemName: symbol)
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(tint)
                    .frame(width: 42, height: 42)
                    .background(Circle().fill(active ? tint.opacity(0.24) : Color(white: 0.16)))
            }
            .buttonStyle(.plain)
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
    }
}

// MARK: - Live Energy OLED Glance

struct WatchEnergyView: View {
    @Environment(WatchAppModel.self) private var model

    var body: some View {
        let e = model.energySnapshot
        let solar = e.solarKw ?? model.snapshot.solarKw
        let load = e.loadKw ?? model.snapshot.loadKw
        let soc = e.soc ?? model.snapshot.batterySoc
        let batKw = e.batteryKw ?? model.snapshot.batteryKw
        let netGrid: Double? = {
            if let imp = e.importKw { return imp - (e.exportKw ?? 0.0) }
            if let exp = e.exportKw { return -exp }
            return model.snapshot.gridKw
        }()

        ScrollView {
            VStack(spacing: 10) {
                if model.isFreePower {
                    Text("FREE POWER ACTIVE")
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(.black)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 2)
                        .background(Capsule().fill(.green))
                }

                // Dual-Arc OLED Gauge (Outer = Battery SoC, Inner = Solar)
                let socFrac = min(max((soc ?? 0.0) / 100.0, 0.0), 1.0)
                let solFrac = min(max((solar ?? 0.0) / 10.0, 0.0), 1.0)
                ZStack {
                    Circle()
                        .trim(from: 0, to: 0.75)
                        .stroke(Color(white: 0.16), style: StrokeStyle(lineWidth: 9, lineCap: .round))
                        .rotationEffect(.degrees(135))
                    Circle()
                        .trim(from: 0, to: 0.75 * socFrac)
                        .stroke(Color.green, style: StrokeStyle(lineWidth: 9, lineCap: .round))
                        .rotationEffect(.degrees(135))
                        .animation(.spring(response: 0.42, dampingFraction: 0.88), value: socFrac)

                    Circle()
                        .trim(from: 0, to: 0.75)
                        .stroke(Color(white: 0.12), style: StrokeStyle(lineWidth: 5, lineCap: .round))
                        .rotationEffect(.degrees(135))
                        .padding(13)
                    Circle()
                        .trim(from: 0, to: 0.75 * solFrac)
                        .stroke(Color.yellow, style: StrokeStyle(lineWidth: 5, lineCap: .round))
                        .rotationEffect(.degrees(135))
                        .padding(13)
                        .animation(.spring(response: 0.42, dampingFraction: 0.88), value: solFrac)

                    VStack(spacing: 2) {
                        Text(soc.map { "\(Int($0.rounded()))%" } ?? (load.map { EnergySnapshot.formatPowerKw($0) } ?? "—"))
                            .font(.system(size: 24, weight: .bold, design: .rounded).monospacedDigit())
                        if let batKw {
                            let sign = batKw > 0.05 ? "+" : ""
                            Text("\(sign)\(EnergySnapshot.formatPowerKw(batKw))")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(batKw >= 0 ? .green : .yellow)
                        } else {
                            Text("Battery")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                .frame(width: 124, height: 124)

                energyRow("Solar", value: solar.map { EnergySnapshot.formatPowerKw($0) } ?? "—", symbol: "sun.max.fill", tint: .yellow)
                energyRow("Home", value: load.map { EnergySnapshot.formatPowerKw($0) } ?? "—", symbol: "house.fill", tint: .cyan)
                let gridLabel: String = {
                    guard let netGrid else { return "Grid" }
                    if netGrid < -0.05 { return "Export" }
                    if netGrid > 0.05 { return "Import" }
                    return "Grid Idle"
                }()
                let gridTint: Color = (netGrid ?? 0) < -0.05
                    ? Color(red: 0.576, green: 0.529, blue: 0.969) // #9387F7 Export violet
                    : ((netGrid ?? 0) > 0.05 ? Color(red: 0.302, green: 0.714, blue: 0.949) : .secondary) // #4DB6F2 Import sky
                energyRow(
                    gridLabel,
                    value: netGrid.map { EnergySnapshot.formatPowerKw(abs($0)) } ?? "—",
                    symbol: "bolt.horizontal.fill",
                    tint: gridTint
                )
            }
            .padding(.horizontal, 4)
        }
        .navigationTitle("Energy")
    }

    private func energyRow(_ label: String, value: String, symbol: String, tint: Color) -> some View {
        HStack {
            Image(systemName: symbol)
                .foregroundStyle(tint)
                .frame(width: 18)
            Text(label)
                .font(.caption)
                .foregroundStyle(.secondary)
            Spacer()
            Text(value)
                .font(.caption.weight(.bold).monospacedDigit())
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Color(white: 0.12)))
    }
}

// MARK: - Security, Locks & Alarm

struct WatchSecurityView: View {
    @Environment(WatchAppModel.self) private var model

    var body: some View {
        List {
            if !model.locks.isEmpty {
                Section("Locks") {
                    ForEach(model.locks) { lock in
                        if lock.state == "locked" {
                            WatchHoldToConfirmRow(
                                title: "Unlock \(lock.name)",
                                subtitle: "Locked · Hold to unlock",
                                systemImage: "lock.fill",
                                tint: .green,
                                enabled: !model.isRestrictedSession
                            ) {
                                model.callService(
                                    domain: "lock",
                                    service: "unlock",
                                    entityIds: [lock.id],
                                    successToast: "Unlocked \(lock.name)"
                                )
                            }
                            .listRowInsets(EdgeInsets())
                            .listRowBackground(Color.clear)
                        } else {
                            Button {
                                WKInterfaceDevice.current().play(.click)
                                model.callService(
                                    domain: "lock",
                                    service: "lock",
                                    entityIds: [lock.id],
                                    successToast: "Locked \(lock.name)"
                                )
                            } label: {
                                Label("Lock \(lock.name)", systemImage: "lock.open.fill")
                                    .foregroundStyle(.red)
                            }
                        }
                    }
                }
            }

            if let alarm = model.primaryAlarm {
                Section("Alarm · \(alarm.state.replacingOccurrences(of: "_", with: " ").capitalized)") {
                    if alarm.state == "disarmed" {
                        Button {
                            WKInterfaceDevice.current().play(.click)
                            model.callService(
                                domain: "alarm_control_panel",
                                service: "alarm_arm_home",
                                entityIds: [alarm.id],
                                successToast: "Armed Home"
                            )
                        } label: {
                            Label("Arm Home", systemImage: "house.and.flag.fill")
                                .foregroundStyle(.green)
                        }
                        Button {
                            WKInterfaceDevice.current().play(.click)
                            model.callService(
                                domain: "alarm_control_panel",
                                service: "alarm_arm_away",
                                entityIds: [alarm.id],
                                successToast: "Armed Away"
                            )
                        } label: {
                            Label("Arm Away", systemImage: "shield.fill")
                                .foregroundStyle(.yellow)
                        }
                    } else {
                        WatchHoldToConfirmRow(
                            title: "Disarm Alarm",
                            subtitle: "Hold to disarm",
                            systemImage: "shield.slash.fill",
                            tint: .red,
                            enabled: !model.isRestrictedSession
                        ) {
                            model.callService(
                                domain: "alarm_control_panel",
                                service: "alarm_disarm",
                                entityIds: [alarm.id],
                                successToast: "Alarm disarmed"
                            )
                        }
                        .listRowInsets(EdgeInsets())
                        .listRowBackground(Color.clear)
                    }
                }
            }

            if !model.openDoorsAndWindows.isEmpty {
                Section("Open Now") {
                    ForEach(model.openDoorsAndWindows) { s in
                        HStack {
                            Image(systemName: "door.left.hand.open")
                                .foregroundStyle(.red)
                            Text(s.name)
                                .font(.caption)
                                .lineLimit(1)
                            Spacer()
                            Text("Open")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.red)
                        }
                    }
                }
            }

            if !model.activeSecurityAlerts.isEmpty {
                Section("Active Sensors") {
                    ForEach(model.activeSecurityAlerts) { a in
                        let isSafety = ["smoke", "gas", "carbon_monoxide", "moisture", "safety"].contains(a.str("device_class") ?? "")
                        HStack {
                            Image(systemName: isSafety ? "exclamationmark.triangle.fill" : "figure.walk.motion")
                                .foregroundStyle(isSafety ? .red : .yellow)
                            Text(a.name)
                                .font(.caption)
                                .lineLimit(1)
                        }
                    }
                }
            }
        }
        .navigationTitle("Security")
    }
}

// MARK: - Family Presence & Watch Dictation Voice Assist

struct WatchFamilyAssistView: View {
    @Environment(WatchAppModel.self) private var model
    @State private var assistPrompt = ""
    @State private var asking = false
    @State private var lastSpoken: String?
    @State private var lastReply: String?

    var body: some View {
        List {
            if !model.isRestrictedSession {
                Section("Voice Assist") {
                    TextField("Dictate command…", text: $assistPrompt)
                        .onSubmit {
                            let clean = assistPrompt.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !clean.isEmpty, !asking else { return }
                            assistPrompt = ""
                            lastSpoken = clean
                            asking = true
                            Task {
                                let res = await model.runAssist(clean)
                                lastReply = res.speech
                                asking = false
                            }
                        }

                    if asking {
                        HStack(spacing: 6) {
                            ProgressView()
                            Text("Thinking…")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    } else if let reply = lastReply {
                        VStack(alignment: .leading, spacing: 3) {
                            if let spoken = lastSpoken {
                                Text("“\(spoken)”")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                            Text(reply)
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.white)
                        }
                    }
                }
            }

            Section("Family (\(model.familyMembers.filter(\.isHome).count)/\(model.familyMembers.count) home)") {
                if model.familyMembers.isEmpty {
                    Text("No family trackers found")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(model.familyMembers) { member in
                        HStack(spacing: 8) {
                            Image(systemName: member.isPaused ? "eye.slash.fill" : "person.circle.fill")
                                .foregroundStyle(member.isPaused ? .secondary : (member.isHome ? .green : .cyan))
                            VStack(alignment: .leading, spacing: 1) {
                                Text(member.name)
                                    .font(.footnote.weight(.semibold))
                                    .lineLimit(1)
                                Text(member.locationLabel)
                                    .font(.caption2)
                                    .foregroundStyle(member.isHome ? .green : .secondary)
                                    .lineLimit(1)
                            }
                            Spacer()
                            if let bat = member.batteryPct {
                                Text("\(bat)%")
                                    .font(.caption2.monospacedDigit().weight(.semibold))
                                    .foregroundStyle(bat <= 20 ? .red : .secondary)
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle("Family")
    }
}

// MARK: - iPhone Auto-Sync & Standalone Setup

struct WatchSetupView: View {
    @Environment(WatchAppModel.self) private var model
    let isSignedIn: Bool

    @State private var manualUrl = ""
    @State private var manualToken = ""
    @State private var connecting = false
    @State private var manualError: String?

    var body: some View {
        List {
            Section {
                if !isSignedIn {
                    Text("Open House Console on your iPhone to sync automatically, or tap Sync below.")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                } else {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(model.haState.currentUser?.name ?? "Signed in")
                            .font(.footnote.weight(.semibold))
                        Text(model.activeEndpointLabel.isEmpty ? "Standby" : model.activeEndpointLabel)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }

                Button {
                    WKInterfaceDevice.current().play(.click)
                    model.requestSyncFromPhone()
                } label: {
                    Label("Sync from iPhone", systemImage: "iphone.radiowaves.left.and.right")
                        .foregroundStyle(.green)
                }

                if isSignedIn {
                    Button {
                        WKInterfaceDevice.current().play(.click)
                        Task { await model.ha.reconnect() }
                        model.showToast("Reconnecting…")
                    } label: {
                        Label("Reconnect", systemImage: "arrow.clockwise")
                            .foregroundStyle(.cyan)
                    }
                }
            } header: {
                Text(isSignedIn ? "Connection" : "House Console")
            }

            if !model.forcedKidMode {
                Section("Standalone Login") {
                    TextField("HA URL (https://…)", text: $manualUrl)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField("Long-Lived Token", text: $manualToken)

                    if let manualError {
                        Text(manualError)
                            .font(.caption2)
                            .foregroundStyle(.red)
                    }

                    if !manualUrl.isEmpty && !manualToken.isEmpty {
                        Button {
                            guard !connecting else { return }
                            connecting = true
                            manualError = nil
                            Task {
                                let res = await model.saveManualLogin(url: manualUrl, token: manualToken)
                                connecting = false
                                switch res {
                                case .success(let home):
                                    model.showToast("Connected to \(home)")
                                case .failure(let err):
                                    manualError = err.localizedDescription
                                }
                            }
                        } label: {
                            Label(connecting ? "Connecting…" : "Connect Directly", systemImage: "bolt.fill")
                                .foregroundStyle(.green)
                        }
                    }
                }
            }

            if isSignedIn && !model.forcedKidMode {
                Section {
                    WatchHoldToConfirmRow(
                        title: "Sign Out",
                        subtitle: "Hold to clear credentials",
                        systemImage: "rectangle.portrait.and.arrow.right",
                        tint: .red
                    ) {
                        Task { await model.signOut() }
                    }
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
                }
            }
        }
        .navigationTitle(isSignedIn ? "Sync" : "Setup")
        .onAppear {
            if manualUrl.isEmpty {
                manualUrl = model.config.haRemoteUrl.isEmpty ? model.config.haLocalUrl : model.config.haRemoteUrl
            }
        }
    }
}
