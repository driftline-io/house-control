import SwiftUI
import WatchKit
import HouseCore

// MARK: - Rooms List

struct WatchRoomsView: View {
    @Environment(WatchAppModel.self) private var model

    var body: some View {
        List {
            if model.areaSummaries.isEmpty {
                Text(model.haState.link == .online ? "No rooms found" : "Loading rooms…")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(model.areaSummaries) { room in
                    NavigationLink(value: WatchRoute.room(room.area.id)) {
                        let parts: [String] = {
                            var out: [String] = []
                            if room.lightsOn > 0 { out.append("\(room.lightsOn) lit") }
                            if room.climatesActive > 0 { out.append("AC on") }
                            if room.coversOpen > 0 { out.append("\(room.coversOpen) open") }
                            if let t = room.tempText { out.append(t) }
                            return out.isEmpty ? ["\(room.lights + room.covers) devices"] : out
                        }()
                        WatchNavRow(
                            title: room.area.name,
                            subtitle: parts.joined(separator: " · "),
                            symbol: room.lightsOn > 0 ? "lightbulb.fill" : "door.left.hand.open",
                            tint: room.lightsOn > 0 ? .yellow : .cyan
                        )
                    }
                }
            }
        }
        .navigationTitle("Rooms")
    }
}

// MARK: - Room Detail (Lights + Dimmer, Climate, Covers with Hold-to-Confirm, Switches/Fans)

struct WatchRoomDetailView: View {
    @Environment(WatchAppModel.self) private var model
    let areaId: String

    private var areaName: String {
        model.visibleAreas.first(where: { $0.id == areaId })?.name ?? "Room"
    }

    var body: some View {
        let lights = model.lightsInArea(areaId)
        let climates = model.climatesInArea(areaId)
        let covers = model.coversInArea(areaId)
        let switches = model.switchesInArea(areaId)

        List {
            if !lights.isEmpty {
                Section("Lights") {
                    ForEach(lights) { light in
                        let pct = light.int("brightness").map { Int((Double($0) / 255.0 * 100.0).rounded()) }
                        HStack(spacing: 6) {
                            Button {
                                WKInterfaceDevice.current().play(.click)
                                model.callService(
                                    domain: "light",
                                    service: light.isOn ? "turn_off" : "turn_on",
                                    entityIds: [light.id]
                                )
                            } label: {
                                HStack(spacing: 7) {
                                    Image(systemName: light.isOn ? "lightbulb.fill" : "lightbulb")
                                        .foregroundStyle(light.isOn ? .yellow : .secondary)
                                    VStack(alignment: .leading, spacing: 1) {
                                        Text(light.name)
                                            .font(.footnote.weight(.medium))
                                            .lineLimit(1)
                                        Text(light.isOn ? (pct.map { "\($0)%" } ?? "On") : "Off")
                                            .font(.caption2)
                                            .foregroundStyle(light.isOn ? .yellow : .secondary)
                                    }
                                    Spacer(minLength: 0)
                                }
                            }
                            .buttonStyle(.plain)

                            NavigationLink(value: WatchRoute.lightDimmer(light.id)) {
                                Image(systemName: "slider.horizontal.3")
                                    .font(.caption)
                                    .foregroundStyle(.yellow)
                                    .padding(6)
                                    .background(Circle().fill(Color.yellow.opacity(0.16)))
                            }
                            .buttonStyle(.plain)
                            .fixedSize()
                        }
                    }
                }
            }

            if !climates.isEmpty {
                Section("Climate") {
                    ForEach(climates) { ac in
                        NavigationLink(value: WatchRoute.climateDial(ac.id)) {
                            let cur = ac.double("current_temperature").map { "\(Int($0.rounded()))°" } ?? "—"
                            let tgt = ac.double("temperature").map { " → \(Int($0.rounded()))°" } ?? ""
                            WatchNavRow(
                                title: ac.name,
                                subtitle: "\(ac.state.capitalized) · \(cur)\(tgt)",
                                symbol: "thermometer.medium",
                                tint: ac.state == "off" ? .secondary : .cyan
                            )
                        }
                    }
                }
            }

            if !covers.isEmpty {
                Section("Covers") {
                    ForEach(covers) { cover in
                        let isOpen = cover.state == "open" || cover.state == "opening"
                        if !isOpen && WatchAppModel.coverRequiresHoldToOpen(cover) {
                            WatchHoldToConfirmRow(
                                title: "Open \(cover.name)",
                                subtitle: "Closed · Hold to open",
                                systemImage: "door.garage.closed",
                                tint: .red,
                                enabled: !model.isRestrictedSession
                            ) {
                                model.callService(
                                    domain: "cover",
                                    service: "open_cover",
                                    entityIds: [cover.id],
                                    successToast: "Opening \(cover.name)"
                                )
                            }
                            .listRowInsets(EdgeInsets())
                            .listRowBackground(Color.clear)
                        } else {
                            Button {
                                WKInterfaceDevice.current().play(.click)
                                model.callService(
                                    domain: "cover",
                                    service: isOpen ? "close_cover" : "open_cover",
                                    entityIds: [cover.id],
                                    successToast: "\(isOpen ? "Closing" : "Opening") \(cover.name)"
                                )
                            } label: {
                                WatchNavRow(
                                    title: cover.name,
                                    subtitle: isOpen ? "Open · Tap to close" : "Closed · Tap to open",
                                    symbol: isOpen ? "blinds.vertical.open" : "blinds.vertical.closed",
                                    tint: isOpen ? .yellow : .green
                                )
                            }
                        }
                    }
                }
            }

            if !switches.isEmpty {
                Section("Switches & Fans") {
                    ForEach(switches) { sw in
                        Toggle(isOn: Binding(
                            get: { sw.isOn },
                            set: { on in
                                WKInterfaceDevice.current().play(.click)
                                model.callService(
                                    domain: sw.domain,
                                    service: on ? "turn_on" : "turn_off",
                                    entityIds: [sw.id]
                                )
                            }
                        )) {
                            Text(sw.name)
                                .font(.footnote)
                                .lineLimit(1)
                        }
                        .tint(.cyan)
                    }
                }
            }
        }
        .navigationTitle(areaName)
    }
}

// MARK: - Digital Crown Light Dimmer (0-100%)

struct WatchLightDimmerView: View {
    @Environment(WatchAppModel.self) private var model
    let entityId: String

    @State private var crownPct: Double = 0
    @State private var initialized = false
    @State private var sendTask: Task<Void, Never>?

    private var entity: Entity? { model.visibleEntities[entityId] }

    private var livePct: Double {
        guard let entity, entity.isOn else { return 0 }
        if let b = entity.int("brightness") {
            return (Double(b) / 255.0 * 100.0).rounded()
        }
        return 100
    }

    var body: some View {
        let pct = Int(crownPct.rounded()).clamped(to: 0...100)
        ZStack {
            Circle()
                .trim(from: 0, to: 0.75)
                .stroke(Color(white: 0.18), style: StrokeStyle(lineWidth: 9, lineCap: .round))
                .rotationEffect(.degrees(135))
                .padding(8)

            Circle()
                .trim(from: 0, to: 0.75 * CGFloat(pct) / 100.0)
                .stroke(Color.yellow, style: StrokeStyle(lineWidth: 9, lineCap: .round))
                .rotationEffect(.degrees(135))
                .padding(8)
                .animation(.spring(response: 0.36, dampingFraction: 0.88), value: pct)

            VStack(spacing: 4) {
                Text(entity?.name ?? "Light")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .padding(.horizontal, 18)

                Text(pct == 0 ? "OFF" : "\(pct)%")
                    .font(.system(size: 30, weight: .bold, design: .rounded).monospacedDigit())
                    .foregroundStyle(pct == 0 ? .secondary : .yellow)

                Text("Turn Digital Crown")
                    .font(.system(size: 9))
                    .foregroundStyle(.secondary)

                HStack(spacing: 14) {
                    Button { adjust(-10) } label: {
                        Image(systemName: "minus")
                            .frame(width: 28, height: 28)
                            .background(Circle().fill(Color(white: 0.18)))
                    }
                    .buttonStyle(.plain)

                    Button { adjust(pct > 0 ? -pct : 80) } label: {
                        Image(systemName: pct > 0 ? "power" : "sun.max.fill")
                            .foregroundStyle(.yellow)
                            .frame(width: 30, height: 30)
                            .background(Circle().fill(Color.yellow.opacity(0.18)))
                    }
                    .buttonStyle(.plain)

                    Button { adjust(10) } label: {
                        Image(systemName: "plus")
                            .frame(width: 28, height: 28)
                            .background(Circle().fill(Color(white: 0.18)))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.top, 2)
            }
        }
        .focusable(true)
        .digitalCrownRotation(
            $crownPct,
            from: 0,
            through: 100,
            by: 5,
            sensitivity: .medium,
            isContinuous: false,
            isHapticFeedbackEnabled: true
        )
        .onAppear {
            crownPct = livePct
            initialized = true
        }
        .onChange(of: crownPct) { _, newValue in
            guard initialized else { return }
            scheduleSend(Int(newValue.rounded()).clamped(to: 0...100))
        }
    }

    private func adjust(_ delta: Int) {
        WKInterfaceDevice.current().play(.click)
        crownPct = Double((Int(crownPct.rounded()) + delta).clamped(to: 0...100))
    }

    private func scheduleSend(_ pct: Int) {
        sendTask?.cancel()
        sendTask = Task { @MainActor in
            try? await Task.sleep(nanoseconds: 250_000_000)
            guard !Task.isCancelled else { return }
            if pct <= 0 {
                model.callService(domain: "light", service: "turn_off", entityIds: [entityId])
            } else {
                model.callService(
                    domain: "light",
                    service: "turn_on",
                    entityIds: [entityId],
                    data: ["brightness_pct": .int(Int64(pct))]
                )
            }
        }
    }
}

// MARK: - Climate List & Digital Crown Thermostat Dial

struct WatchClimateListView: View {
    @Environment(WatchAppModel.self) private var model

    var body: some View {
        List {
            if model.houseClimates.isEmpty {
                Text("No thermostats found")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(model.houseClimates) { ac in
                    NavigationLink(value: WatchRoute.climateDial(ac.id)) {
                        let cur = ac.double("current_temperature").map { "\(Int($0.rounded()))°" } ?? "—"
                        let tgt = ac.double("temperature").map { String(format: " · Set %.1f°", $0) } ?? ""
                        let tint: Color = {
                            switch ac.state {
                            case "cool", "dry": return .cyan
                            case "heat": return .orange
                            case "off": return .secondary
                            default: return .green
                            }
                        }()
                        WatchNavRow(
                            title: ac.name,
                            subtitle: "\(ac.state.capitalized) · \(cur)\(tgt)",
                            symbol: ac.state == "heat" ? "flame.fill" : "snowflake",
                            tint: tint
                        )
                    }
                }
            }
        }
        .navigationTitle("Climate")
    }
}

struct WatchClimateDialView: View {
    @Environment(WatchAppModel.self) private var model
    let entityId: String

    @State private var targetTemp: Double = 22.0
    @State private var initialized = false
    @State private var sendTask: Task<Void, Never>?

    private var ac: Entity? { model.visibleEntities[entityId] }
    private var isFahrenheit: Bool {
        model.unitPrefs.haIsFahrenheit ||
            (ac?.str("temperature_unit")?.lowercased().contains("f") ?? false) ||
            ((ac?.double("min_temp") ?? 0.0) > 40.0 || (ac?.double("max_temp") ?? 0.0) > 45.0)
    }
    private var minTemp: Double { ac?.double("min_temp") ?? (isFahrenheit ? 50.0 : 16.0) }
    private var maxTemp: Double { max(ac?.double("max_temp") ?? (isFahrenheit ? 90.0 : 30.0), minTemp + 1.0) }
    private var stepTemp: Double { ac?.double("target_temp_step").flatMap { $0 > 0 ? $0 : nil } ?? (isFahrenheit ? 1.0 : 0.5) }

    private var modes: [String] {
        let m = ac?.strings("hvac_modes") ?? []
        return m.isEmpty ? ["off", "cool", "heat", "dry", "auto"] : m
    }

    private var dialColor: Color {
        switch ac?.state {
        case "cool", "dry": return .cyan
        case "heat": return .orange
        case "off": return .secondary
        default: return .green
        }
    }

    var body: some View {
        let frac = CGFloat(((targetTemp - minTemp) / max(maxTemp - minTemp, 1.0)).clamped(to: 0.0...1.0))

        ZStack {
            Circle()
                .trim(from: 0, to: 0.75)
                .stroke(Color(white: 0.18), style: StrokeStyle(lineWidth: 9, lineCap: .round))
                .rotationEffect(.degrees(135))
                .padding(8)

            Circle()
                .trim(from: 0, to: 0.75 * frac)
                .stroke(dialColor, style: StrokeStyle(lineWidth: 9, lineCap: .round))
                .rotationEffect(.degrees(135))
                .padding(8)
                .animation(.spring(response: 0.36, dampingFraction: 0.88), value: frac)

            VStack(spacing: 3) {
                Text(ac?.name ?? "Climate")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .padding(.horizontal, 18)

                Text(stepTemp >= 1.0 || targetTemp.truncatingRemainder(dividingBy: 1.0) == 0.0
                    ? "\(Int(targetTemp.rounded()))°"
                    : String(format: "%.1f°", targetTemp))
                    .font(.system(size: 28, weight: .bold, design: .rounded).monospacedDigit())
                    .foregroundStyle(.white)

                let nowStr = ac?.double("current_temperature").map { " · Now \(Int($0.rounded()))°" } ?? ""
                Text("\((ac?.state ?? "off").uppercased())\(nowStr)")
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(dialColor)

                HStack(spacing: 10) {
                    Button { step(-stepTemp) } label: {
                        Image(systemName: "minus")
                            .frame(width: 26, height: 26)
                            .background(Circle().fill(Color(white: 0.18)))
                    }
                    .buttonStyle(.plain)

                    Button { cycleMode() } label: {
                        Text("Mode")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(dialColor)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Capsule().fill(Color(white: 0.18)))
                    }
                    .buttonStyle(.plain)

                    Button { step(stepTemp) } label: {
                        Image(systemName: "plus")
                            .frame(width: 26, height: 26)
                            .background(Circle().fill(Color(white: 0.18)))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.top, 2)
            }
        }
        .focusable(true)
        .digitalCrownRotation(
            $targetTemp,
            from: minTemp,
            through: maxTemp,
            by: stepTemp,
            sensitivity: .medium,
            isContinuous: false,
            isHapticFeedbackEnabled: true
        )
        .onAppear {
            targetTemp = ac?.double("temperature") ?? (isFahrenheit ? 72.0 : 22.0)
            initialized = true
        }
        .onChange(of: targetTemp) { _, nextVal in
            guard initialized else { return }
            let snapped = (nextVal / stepTemp).rounded() * stepTemp
            scheduleTemp(snapped)
        }
    }

    private func step(_ delta: Double) {
        WKInterfaceDevice.current().play(.click)
        targetTemp = ((targetTemp + delta) / stepTemp).rounded() * stepTemp
        targetTemp = targetTemp.clamped(to: minTemp...maxTemp)
    }

    private func cycleMode() {
        WKInterfaceDevice.current().play(.click)
        let idx = modes.firstIndex(of: ac?.state ?? "off") ?? 0
        let nextMode = modes[(idx + 1) % modes.count]
        model.callService(
            domain: "climate",
            service: "set_hvac_mode",
            entityIds: [entityId],
            data: ["hvac_mode": .string(nextMode)],
            successToast: "Mode: \(nextMode)"
        )
    }

    private func scheduleTemp(_ temp: Double) {
        sendTask?.cancel()
        sendTask = Task { @MainActor in
            try? await Task.sleep(nanoseconds: 300_000_000)
            guard !Task.isCancelled else { return }
            model.callService(
                domain: "climate",
                service: "set_temperature",
                entityIds: [entityId],
                data: ["temperature": .double(temp)]
            )
        }
    }
}

private extension Comparable {
    func clamped(to range: ClosedRange<Self>) -> Self {
        min(max(self, range.lowerBound), range.upperBound)
    }
}
