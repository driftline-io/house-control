import SwiftUI
import HouseCore

/// Devices & Appliances tab combining Android `Appliances.kt` dedicated cards (Vacuum, Pool,
/// Coffee, Washer, Dryer, Dishwasher) and general household Switches, Fans, Scenes & Scripts.
struct DevicesTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    private enum CategoryFilter: String, CaseIterable, Identifiable {
        case all = "All"
        case appliances = "Appliances"
        case switches = "Switches"
        case fans = "Fans"
        case scenes = "Scenes & Scripts"

        var id: String { rawValue }
    }

    @State private var filter: CategoryFilter = .all
    @State private var searchText = ""

    private var sortMode: TabSortMode {
        app.sortMode(for: "devices")
    }

    private var vacuums: [Entity] {
        TabSort.sortByMode(
            app.visibleEntities.values.filter { $0.domain == "vacuum" },
            mode: sortMode,
            nameOf: \.name,
            lastUsedSecOf: {
                TabSort.effectiveLastUsedSec(entity: $0, localTouches: app.recencyTouches, historyTimes: app.recencyHistoryTimes)
            }
        )
    }

    private var hasPool: Bool {
        EntityResolver.hasPool(config: app.config, entities: app.haState.entities)
    }

    private var hasCoffee: Bool {
        app.config.entities.coffeeSwitch.nilIfBlank.flatMap { app.haState.entities[$0] } != nil
    }

    private var hasWasher: Bool {
        let ec = app.config.entities
        return [ec.washerSwitch, ec.washerStatus, ec.washerPower].contains { !$0.isEmpty && app.haState.entities[$0] != nil }
    }

    private var hasDryer: Bool {
        let ec = app.config.entities
        return [ec.dryerRunning, ec.dryerStatus, ec.dryerPower].contains { !$0.isEmpty && app.haState.entities[$0] != nil }
    }

    private var hasDishwasher: Bool {
        let ec = app.config.entities
        return [ec.dishwasherState, ec.dishwasherStatus, ec.dishwasherPower].contains { !$0.isEmpty && app.haState.entities[$0] != nil }
    }

    private var consoleNodes: [FleetConsoleNode] {
        FleetConsoleHealth.collectNodes(entities: app.haState.entities)
    }

    private var hasAnyAppliance: Bool {
        !vacuums.isEmpty || hasPool || hasCoffee || hasWasher || hasDryer || hasDishwasher
    }

    private var filteredEntities: [Entity] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let allowedDomains: Set<String>
        switch filter {
        case .all: allowedDomains = ["switch", "input_boolean", "fan", "scene", "script"]
        case .appliances: allowedDomains = []
        case .switches: allowedDomains = ["switch", "input_boolean"]
        case .fans: allowedDomains = ["fan"]
        case .scenes: allowedDomains = ["scene", "script"]
        }
        let items = app.visibleEntities.values.filter { e in
            guard allowedDomains.contains(e.domain) else { return false }
            if !q.isEmpty && !e.name.lowercased().contains(q) && !e.id.lowercased().contains(q) {
                return false
            }
            return true
        }
        return TabSort.sortByMode(
            items,
            mode: sortMode,
            nameOf: \.name,
            lastUsedSecOf: {
                TabSort.effectiveLastUsedSec(entity: $0, localTouches: app.recencyTouches, historyTimes: app.recencyHistoryTimes)
            }
        )
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                // Filter strip + Sort pill
                HStack(spacing: 8) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(CategoryFilter.allCases) { cat in
                                WcChip(cat.rawValue, active: filter == cat) {
                                    filter = cat
                                }
                            }
                        }
                    }
                    TabSortPill(mode: sortMode) {
                        app.toggleSortMode(for: "devices")
                    }
                }

                // Search field for non-appliance browsing
                if filter != .appliances {
                    HStack(spacing: 10) {
                        Image(systemName: "magnifyingglass")
                            .foregroundStyle(t.inkMuted)
                        TextField("Filter devices, switches, scenes…", text: $searchText)
                            .font(WcFont.body)
                            .foregroundStyle(t.ink)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        if !searchText.isEmpty {
                            Button { searchText = "" } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundStyle(t.inkDim)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(11)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.surface))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                }

                // Screens & Consoles Fleet Health
                if !consoleNodes.isEmpty && searchText.isEmpty && (filter == .all || filter == .appliances) {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader(
                            "Screens & Consoles",
                            subtitle: "\(consoleNodes.filter(\.available).count)/\(consoleNodes.count) online"
                        )
                        LazyVGrid(
                            columns: [GridItem(.adaptive(minimum: 260, maximum: 460), spacing: 10)],
                            spacing: 10
                        ) {
                            ForEach(consoleNodes) { node in
                                consoleNodeCard(node)
                            }
                        }
                    }
                }

                // Dedicated Appliance cards (Vacuums, Coffee, Pool, Laundry, Dishwasher)
                if (filter == .all || filter == .appliances) && searchText.isEmpty && hasAnyAppliance {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader("Appliances & Equipment")
                        LazyVGrid(
                            columns: [GridItem(.adaptive(minimum: 300, maximum: 500), spacing: 12)],
                            spacing: 12
                        ) {
                            ForEach(vacuums) { vac in
                                vacuumCard(vac)
                            }
                            if hasCoffee {
                                coffeeCard
                            }
                            if hasPool {
                                poolCard
                            }
                            if hasWasher {
                                laundryCard(
                                    title: "Washing Machine",
                                    symbol: "washer.fill",
                                    switchId: app.config.entities.washerSwitch,
                                    statusId: app.config.entities.washerPhase.isEmpty ? app.config.entities.washerStatus : app.config.entities.washerPhase,
                                    powerId: app.config.entities.washerPower,
                                    accent: WcTokens.skyHex
                                )
                            }
                            if hasDryer {
                                laundryCard(
                                    title: "Clothes Dryer",
                                    symbol: "dryer.fill",
                                    switchId: app.config.entities.dryerRunning,
                                    statusId: app.config.entities.dryerStatus,
                                    powerId: app.config.entities.dryerPower,
                                    accent: t.amber
                                )
                            }
                            if hasDishwasher {
                                laundryCard(
                                    title: "Dishwasher",
                                    symbol: "dishwasher.fill",
                                    switchId: app.config.entities.dishwasherState,
                                    statusId: app.config.entities.dishwasherStatus.isEmpty ? app.config.entities.dishwasherState : app.config.entities.dishwasherStatus,
                                    powerId: app.config.entities.dishwasherPower,
                                    accent: WcTokens.skyHex
                                )
                            }
                        }
                    }
                }

                // General controllable devices
                if filter != .appliances {
                    if filteredEntities.isEmpty && (filter != .all || !searchText.isEmpty || !hasAnyAppliance) {
                        EmptyStateCard(
                            symbol: "cpu",
                            title: searchText.isEmpty ? "No \(filter == .all ? "Devices" : filter.rawValue) Found" : "No Matching Devices",
                            message: searchText.isEmpty
                                ? "Switches, fans, vacuums, appliances, scenes, and scripts from Home Assistant will appear here."
                                : "Try a different search term or clear your filter.",
                            actionTitle: (!searchText.isEmpty || filter != .all) ? "Reset Filters" : nil,
                            action: (!searchText.isEmpty || filter != .all) ? {
                                searchText = ""
                                filter = .all
                            } : nil
                        )
                    } else if !filteredEntities.isEmpty {
                        VStack(alignment: .leading, spacing: 10) {
                            WcSectionHeader(filter == .all ? "Switches, Fans & Scenes" : filter.rawValue, subtitle: "\(filteredEntities.count) items")
                            LazyVGrid(
                                columns: [GridItem(.adaptive(minimum: 260, maximum: 460), spacing: 10)],
                                spacing: 10
                            ) {
                                ForEach(filteredEntities) { entity in
                                    DeviceEntityRowCard(entity: entity)
                                }
                            }
                        }
                    }
                } else if !hasAnyAppliance {
                    EmptyStateCard(
                        symbol: "washer",
                        title: "No Appliances Configured",
                        message: "Run Auto-Detect Entities in Settings to link your robot vacuum, coffee machine, pool, washer, dryer, or dishwasher.",
                        actionTitle: "Open Settings",
                        action: { app.showSettings = true }
                    )
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
    }

    // MARK: - Dedicated Appliance Cards

    private func consoleNodeCard(_ node: FleetConsoleNode) -> some View {
        WcCard(padding: 16, cornerRadius: 20, activeTint: node.available ? (node.screenOn == true ? t.accent : nil) : t.alert) {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 10) {
                    Image(systemName: node.screenOn == true ? "ipad.landscape" : "tablet")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(node.available ? t.accent : t.alert)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(node.name)
                            .font(WcFont.title)
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                        Text(
                            !node.available ? "Offline" :
                                (node.screenOn == true ? "Screen awake" : (node.screenOn == false ? "Screen asleep" : "Connected"))
                        )
                        .font(WcFont.bodySm)
                        .foregroundStyle(node.available ? t.inkMuted : t.alert)
                    }
                    Spacer()
                    if let pct = node.batteryPct {
                        StatusBadge(
                            text: node.charging == true ? "\(pct)% ⚡" : "\(pct)%",
                            color: pct <= 20 ? t.alert : t.accent2
                        )
                    }
                }
                HStack(spacing: 10) {
                    if let temp = node.batteryTempC {
                        Text(String(format: "Battery %.1f°C", temp))
                            .font(WcFont.micro)
                            .foregroundStyle(temp >= 43 ? t.alert : t.inkMuted)
                    }
                    if let lux = node.lux {
                        Text("\(lux) lx")
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkMuted)
                    }
                    if let motion = node.motionOn {
                        Text(motion ? "Motion active" : "Still")
                            .font(WcFont.micro)
                            .foregroundStyle(motion ? t.accent2 : t.inkDim)
                    }
                }
            }
        }
    }

    private func vacuumCard(_ vac: Entity) -> some View {
        let running = vac.state == "cleaning" || vac.state == "returning"
        let battery = vac.int("battery_level")
        return WcCard(padding: 18, cornerRadius: 22, activeTint: running ? t.accent2 : nil) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill((running ? t.accent2 : t.accent).opacity(0.16))
                            .frame(width: 40, height: 40)
                        Image(systemName: "bubbles.and.sparkles.fill")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(running ? t.accent2 : t.inkMuted)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(vac.name)
                            .font(WcFont.title)
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                        Text(vac.state.replacingOccurrences(of: "_", with: " ").capitalized)
                            .font(WcFont.bodySm)
                            .foregroundStyle(running ? t.accent2 : t.inkMuted)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    if let battery {
                        StatusBadge(text: "\(battery)%", color: battery > 25 ? t.accent2 : t.alert)
                    }
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    WcChip("Clean", symbol: "play.fill", active: vac.state == "cleaning", activeColor: t.accent2) {
                        app.controlVacuum(vac, service: "start")
                    }
                    WcChip("Pause", symbol: "pause.fill") {
                        app.controlVacuum(vac, service: "pause")
                    }
                    WcChip("Dock", symbol: "house.fill") {
                        app.controlVacuum(vac, service: "return_to_base")
                    }
                    WcChip("Locate", symbol: "wave.3.right") {
                        app.controlVacuum(vac, service: "locate")
                    }
                }
            }
        }
    }

    private var coffeeCard: some View {
        let ec = app.config.entities
        let power = app.haState.entities[ec.coffeeSwitch]
        let isOn = power?.isOn == true
        let steam = ec.coffeeSteamBoiler.nilIfBlank.flatMap { app.haState.entities[$0] }
        let tankEmpty = ec.coffeeTankEmpty.nilIfBlank.flatMap { app.haState.entities[$0]?.isOn } == true

        return WcCard(padding: 18, cornerRadius: 22, activeTint: isOn ? t.amber : nil) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 12) {
                    Image(systemName: "cup.and.saucer.fill")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(isOn ? t.amber : t.inkMuted)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Coffee Machine")
                            .font(WcFont.title)
                            .foregroundStyle(t.ink)
                        Text(tankEmpty ? "Water tank empty" : (isOn ? "Heating / Ready" : "Off"))
                            .font(WcFont.bodySm)
                            .foregroundStyle(tankEmpty ? t.alert : (isOn ? t.amber : t.inkMuted))
                    }
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { isOn },
                        set: { _ in app.toggleById(ec.coffeeSwitch) }
                    ))
                    .labelsHidden()
                    .tint(t.amber)
                }

                if let steam {
                    WcChip("Steam Boiler", symbol: "humidity.fill", active: steam.isOn, activeColor: t.amber) {
                        app.toggleEntity(steam)
                    }
                }
            }
        }
    }

    private var poolCard: some View {
        let ec = app.config.entities
        let waterTemp = ec.poolWaterTemp.nilIfBlank.flatMap { app.haState.entities[$0] }.flatMap { Double($0.state) }
        let pump = ec.poolPump.nilIfBlank.flatMap { app.haState.entities[$0] }
        let lights = ec.poolLights.nilIfBlank.flatMap { app.haState.entities[$0] }
        let jets = ec.poolJets.nilIfBlank.flatMap { app.haState.entities[$0] }
        let bubbles = ec.poolBubbles.nilIfBlank.flatMap { app.haState.entities[$0] }
        let active = (pump?.isOn == true) || (lights?.isOn == true) || (jets?.isOn == true)

        return WcCard(padding: 18, cornerRadius: 22, activeTint: active ? WcTokens.skyHex : nil) {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Image(systemName: "figure.pool.swim")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(WcTokens.skyHex)
                    Text("Pool & Spa")
                        .font(WcFont.title)
                        .foregroundStyle(t.ink)
                    Spacer()
                    if let waterTemp {
                        Text(String(format: "%.1f°", waterTemp))
                            .font(WcFont.headlineSm)
                            .foregroundStyle(WcTokens.skyHex)
                    }
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    if let pump {
                        WcChip("Pump", symbol: "fan.fill", active: pump.isOn, activeColor: WcTokens.skyHex) {
                            app.toggleEntity(pump)
                        }
                    }
                    if let lights {
                        WcChip("Lights", symbol: "lightbulb.fill", active: lights.isOn, activeColor: t.amber) {
                            app.toggleEntity(lights)
                        }
                    }
                    if let jets {
                        WcChip("Jets", symbol: "wind", active: jets.isOn, activeColor: WcTokens.skyHex) {
                            app.toggleEntity(jets)
                        }
                    }
                    if let bubbles {
                        WcChip("Bubbles", symbol: "bubbles.and.sparkles", active: bubbles.isOn, activeColor: WcTokens.skyHex) {
                            app.toggleEntity(bubbles)
                        }
                    }
                }
            }
        }
    }

    private func laundryCard(
        title: String,
        symbol: String,
        switchId: String,
        statusId: String,
        powerId: String,
        accent: Color
    ) -> some View {
        let powerWatts = powerId.nilIfBlank.flatMap { app.haState.entities[$0] }.flatMap { Double($0.state) } ?? 0.0
        let statusEntity = statusId.nilIfBlank.flatMap { app.haState.entities[$0] }
        let switchEntity = switchId.nilIfBlank.flatMap { app.haState.entities[$0] }
        let active = powerWatts >= 15.0 || switchEntity?.isOn == true
        let statusLabel = statusEntity?.state.replacingOccurrences(of: "_", with: " ").capitalized ?? (active ? "Running" : "Idle")

        return WcCard(padding: 18, cornerRadius: 22, activeTint: active ? accent : nil) {
            HStack(spacing: 12) {
                ZStack {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(accent.opacity(0.16))
                        .frame(width: 40, height: 40)
                    Image(systemName: symbol)
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(active ? accent : t.inkMuted)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(WcFont.title)
                        .foregroundStyle(t.ink)
                    Text(powerWatts >= 15.0 ? "\(statusLabel) · \(Int(powerWatts.rounded())) W" : statusLabel)
                        .font(WcFont.bodySm)
                        .foregroundStyle(active ? accent : t.inkMuted)
                }
                Spacer()
                if let sw = switchEntity, sw.domain == "switch" {
                    Toggle("", isOn: Binding(
                        get: { sw.isOn },
                        set: { _ in app.toggleEntity(sw) }
                    ))
                    .labelsHidden()
                    .tint(accent)
                }
            }
        }
    }
}

// MARK: - Reusable Switch / Fan / Lock / Scene Row Card

struct DeviceEntityRowCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let entity: Entity
    @State private var fanDraft: Double?
    @State private var confirmUnlock = false

    private var isActive: Bool {
        if entity.domain == "lock" { return entity.state == "locked" }
        return entity.isOn
    }

    var body: some View {
        let tint: Color = {
            if entity.domain == "lock" { return isActive ? t.accent2 : t.alert }
            if entity.domain == "fan" { return WcTokens.skyHex }
            return t.accent
        }()

        WcCard(padding: 15, cornerRadius: 20, activeTint: isActive && entity.domain != "lock" ? tint : nil) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 12) {
                    Image(systemName: symbol)
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(isActive ? tint : t.inkMuted)
                        .frame(width: 26)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(entity.name)
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                        Text(subtitle)
                            .font(WcFont.bodySm)
                            .foregroundStyle(isActive ? tint : t.inkMuted)
                            .lineLimit(1)
                    }

                    Spacer(minLength: 6)

                    if entity.domain == "scene" || entity.domain == "script" {
                        Button {
                            app.toggleEntity(entity)
                        } label: {
                            Text("Run")
                                .font(WcFont.bodySmSemi)
                                .lineLimit(1)
                                .fixedSize(horizontal: true, vertical: false)
                                .foregroundStyle(.white)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 7)
                                .background(Capsule().fill(t.accent))
                        }
                        .buttonStyle(.plain)
                    } else if entity.domain == "lock" {
                        let isLocked = entity.state == "locked"
                        Button {
                            if isLocked {
                                confirmUnlock = true
                            } else {
                                app.toggleEntity(entity)
                            }
                        } label: {
                            Text(isLocked ? "Unlock…" : "Lock")
                                .font(WcFont.bodySmSemi)
                                .lineLimit(1)
                                .fixedSize(horizontal: true, vertical: false)
                                .foregroundStyle(.white)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 7)
                                .background(Capsule().fill(isLocked ? t.accent2 : t.alert))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(isLocked ? "Unlock \(entity.name) (requires confirmation)" : "Lock \(entity.name)")
                        .confirmationDialog(
                            "Unlock \(entity.name)?",
                            isPresented: $confirmUnlock,
                            titleVisibility: .visible
                        ) {
                            Button("Unlock \(entity.name)", role: .destructive) {
                                app.toggleEntity(entity)
                            }
                            Button("Cancel", role: .cancel) {}
                        } message: {
                            Text("Confirm before unlocking this door.")
                        }
                    } else {
                        Toggle("", isOn: Binding(
                            get: { entity.isOn },
                            set: { _ in app.toggleEntity(entity) }
                        ))
                        .labelsHidden()
                        .tint(tint)
                        .disabled(!entity.available)
                    }
                }

                if entity.domain == "fan", let pct = entity.int("percentage") {
                    HStack(spacing: 10) {
                        Text("SPEED")
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkDim)
                        Slider(
                            value: Binding(
                                get: { fanDraft ?? Double(pct) },
                                set: { fanDraft = $0 }
                            ),
                            in: 0...100,
                            step: 10,
                            onEditingChanged: { editing in
                                if !editing, let committed = fanDraft {
                                    fanDraft = nil
                                    app.setFanPercentage(entity, pct: Int(committed.rounded()))
                                }
                            }
                        )
                        .tint(WcTokens.skyHex)
                        Text("\(Int((fanDraft ?? Double(pct)).rounded()))%")
                            .font(WcFont.bodySmSemi)
                            .monospacedDigit()
                            .foregroundStyle(t.inkMuted)
                            .frame(width: 38, alignment: .trailing)
                    }
                }
            }
        }
    }

    private var symbol: String {
        switch entity.domain {
        case "fan": return "fan.fill"
        case "lock": return entity.state == "locked" ? "lock.fill" : "lock.open.fill"
        case "scene", "script": return "sparkles"
        default: return "power"
        }
    }

    private var subtitle: String {
        if !entity.available { return "Unavailable" }
        if entity.domain == "fan", let pct = entity.int("percentage"), entity.isOn {
            return "\(pct)% speed"
        }
        return entity.state.replacingOccurrences(of: "_", with: " ").capitalized
    }
}
