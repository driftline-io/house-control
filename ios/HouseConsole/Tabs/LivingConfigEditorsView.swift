import SwiftUI
import HouseCore

// MARK: - Shared Reusable Picker & Stepper Controls

private struct ConfigStepperRow: View {
    @Environment(\.wcTokens) private var t
    let label: String
    let subtitle: String?
    let valueText: String
    let onMinus: () -> Void
    let onPlus: () -> Void

    init(
        _ label: String,
        subtitle: String? = nil,
        valueText: String,
        onMinus: @escaping () -> Void,
        onPlus: @escaping () -> Void
    ) {
        self.label = label
        self.subtitle = subtitle
        self.valueText = valueText
        self.onMinus = onMinus
        self.onPlus = onPlus
    }

    var body: some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text(label)
                    .font(WcFont.bodySmSemi)
                    .foregroundStyle(t.ink)
                if let subtitle, !subtitle.isEmpty {
                    Text(subtitle)
                        .font(WcFont.micro)
                        .foregroundStyle(t.inkMuted)
                }
            }
            Spacer(minLength: 6)
            HStack(spacing: 8) {
                Button {
                    Haptics.selection()
                    onMinus()
                } label: {
                    Image(systemName: "minus")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(t.ink)
                        .frame(width: 30, height: 30)
                        .background(Circle().fill(t.surface))
                        .overlay(Circle().strokeBorder(t.border, lineWidth: 1))
                }
                .buttonStyle(.plain)

                Text(valueText)
                    .font(WcFont.bodySmSemi)
                    .monospacedDigit()
                    .foregroundStyle(t.accent)
                    .fixedSize(horizontal: true, vertical: false)

                Button {
                    Haptics.selection()
                    onPlus()
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(t.ink)
                        .frame(width: 30, height: 30)
                        .background(Circle().fill(t.surface))
                        .overlay(Circle().strokeBorder(t.border, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(11)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))
    }
}

private struct SingleEntityChipPicker: View {
    @Environment(\.wcTokens) private var t
    let title: String
    @Binding var selectedId: String
    let candidates: [Entity]
    let emptyLabel: String

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title)
                .font(WcFont.bodySmSemi)
                .foregroundStyle(t.ink)
            WcFlowLayout(spacing: 6, lineSpacing: 6) {
                WcChip(emptyLabel, active: selectedId.isEmpty) {
                    selectedId = ""
                }
                ForEach(Array(candidates.prefix(24))) { ent in
                    WcChip(ent.name, active: selectedId == ent.id) {
                        selectedId = ent.id
                    }
                }
            }
        }
    }
}

private struct MultiEntityChipPicker: View {
    @Environment(\.wcTokens) private var t
    let title: String
    @Binding var selectedIds: [String]
    let candidates: [Entity]

    var body: some View {
        let selSet = Set(selectedIds)
        VStack(alignment: .leading, spacing: 6) {
            Text("\(title) (\(selSet.count))")
                .font(WcFont.bodySmSemi)
                .foregroundStyle(t.ink)
            if candidates.isEmpty {
                Text("No matching entities available")
                    .font(WcFont.bodySm)
                    .foregroundStyle(t.inkMuted)
            } else {
                WcFlowLayout(spacing: 6, lineSpacing: 6) {
                    ForEach(Array(candidates.prefix(32))) { ent in
                        let sel = selSet.contains(ent.id)
                        WcChip(ent.name, active: sel) {
                            if sel {
                                selectedIds.removeAll { $0 == ent.id }
                            } else {
                                selectedIds.append(ent.id)
                            }
                        }
                    }
                }
            }
        }
    }
}

// MARK: - 1. Visual Entity Config Editor Sheet (eliminates JSON need)

private enum EntityEditorCategory: String, CaseIterable, Identifiable {
    case energy = "Energy"
    case vehicles = "EVs"
    case pool = "Pool"
    case appliances = "Appliances"
    case weatherDoorbell = "Weather & Doorbell"

    var id: String { rawValue }
}

private struct EntityFieldBinding: Identifiable {
    let id: String
    let label: String
    let domains: Set<String>
    let get: (EntityConfig) -> String
    let set: (inout EntityConfig, String) -> Void
}

struct EntityConfigEditorSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let onOpenJsonFallback: () -> Void

    @State private var draft = EntityConfig()
    @State private var category: EntityEditorCategory = .energy
    @State private var searchText = ""
    @State private var pickingField: EntityFieldBinding?
    @State private var detectBanner: String?
    @State private var showSetupDoctor = false
    @State private var pendingDoctorPatch: EntityDoctorPatch?

    var body: some View {
        let allEntities = app.haState.entities
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        HStack(spacing: 8) {
                            WcChip("Auto-Detect from HA", symbol: "sparkles", active: true) {
                                let res = EntityAutoDetector.detect(current: draft, entities: allEntities)
                                draft = res.config
                                detectBanner = res.filledCount > 0
                                    ? "Filled \(res.filledCount) entity mappings — review and tap Save."
                                    : "No additional unconfigured matches found."
                            }
                            WcChip("Check Setup", symbol: "wrench.and.screwdriver") {
                                showSetupDoctor = true
                            }
                            WcChip("JSON", symbol: "curlybraces") {
                                dismiss()
                                onOpenJsonFallback()
                            }
                        }

                        if let detectBanner {
                            Text(detectBanner)
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.accent)
                        }

                        WcFlowLayout(spacing: 6, lineSpacing: 6) {
                            ForEach(EntityEditorCategory.allCases) { cat in
                                WcChip(cat.rawValue, active: category == cat) {
                                    category = cat
                                }
                            }
                        }

                        TextField("Filter fields or entities…", text: $searchText)
                            .textFieldStyle(.roundedBorder)

                        let bindings = fields(for: category).filter { item in
                            let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                            guard !q.isEmpty else { return true }
                            return item.label.lowercased().contains(q)
                                || item.get(draft).lowercased().contains(q)
                        }

                        WcCard(padding: 14) {
                            VStack(spacing: 8) {
                                ForEach(bindings) { field in
                                    let currentId = field.get(draft)
                                    let ent = allEntities[currentId]
                                    Button {
                                        pickingField = field
                                    } label: {
                                        HStack(spacing: 10) {
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(field.label)
                                                    .font(WcFont.bodySmSemi)
                                                    .foregroundStyle(t.ink)
                                                Text(currentId.isEmpty ? "Not mapped — tap to pick" : "\(ent?.name ?? currentId) · \(ent?.state ?? "—")")
                                                    .font(WcFont.micro)
                                                    .foregroundStyle(currentId.isEmpty ? t.inkDim : t.accent)
                                                    .lineLimit(1)
                                                    .truncationMode(.middle)
                                            }
                                            Spacer()
                                            Image(systemName: "chevron.right")
                                                .font(.system(size: 12, weight: .semibold))
                                                .foregroundStyle(t.inkDim)
                                        }
                                        .padding(10)
                                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Configure Entities")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        let clean = draft.withEvs(draft.resolvedEvs())
                        app.saveEntityConfig(clean)
                        Haptics.success()
                        dismiss()
                    }
                    .font(WcFont.bodySmSemi)
                }
            }
        }
        .onAppear {
            var initCfg = app.config.entities
            initCfg = initCfg.withEvs(initCfg.resolvedEvs())
            draft = initCfg
        }
        .sheet(item: $pickingField) { field in
            EntityChoiceSheet(
                title: field.label,
                domains: field.domains,
                currentId: field.get(draft),
                entities: Array(allEntities.values)
            ) { pickedId in
                var copy = draft
                field.set(&copy, pickedId)
                draft = copy
            }
        }
        .sheet(isPresented: $showSetupDoctor) {
            let report = EntityDoctorAdapter.scan(config: draft, entities: allEntities, areaOf: app.haState.areaOf)
            NavigationStack {
                List {
                    Section {
                        Text("Read-only scan of \(report.scannedRefs) configured mappings. Review any replacement below before applying.")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                    if report.totalIssues == 0 {
                        Section {
                            Label("All \(report.scannedRefs) configured entity mappings are healthy.", systemImage: "checkmark.circle.fill")
                                .foregroundStyle(t.accent2)
                        }
                    }
                    if !report.missingIssues.isEmpty {
                        Section("Missing Entities") {
                            ForEach(report.missingIssues) { issue in
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("\(issue.friendlyName) (\(issue.category))").font(WcFont.bodySmSemi)
                                        Text(issue.detail).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                    }
                                    Spacer()
                                    if let patch = issue.patch {
                                        Button("Review Fix") { pendingDoctorPatch = patch }
                                            .buttonStyle(.borderedProminent)
                                    }
                                }
                            }
                        }
                    }
                    if !report.unavailableIssues.isEmpty {
                        Section("Unavailable 24h+") {
                            ForEach(report.unavailableIssues.prefix(10)) { issue in
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(issue.friendlyName).font(WcFont.bodySmSemi)
                                    Text(issue.detail).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                }
                            }
                        }
                    }
                    if !report.unassignedAreaIssues.isEmpty {
                        Section("Unassigned Room / Area") {
                            ForEach(report.unassignedAreaIssues.prefix(8)) { issue in
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(issue.friendlyName).font(WcFont.bodySmSemi)
                                    Text(issue.detail).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                }
                            }
                        }
                    }
                }
                .navigationTitle("Setup Doctor")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Done") { showSetupDoctor = false }
                    }
                }
                .alert(
                    "Apply Entity Replacement?",
                    isPresented: Binding(get: { pendingDoctorPatch != nil }, set: { if !$0 { pendingDoctorPatch = nil } })
                ) {
                    Button("Apply Fix") {
                        if let patch = pendingDoctorPatch {
                            draft = EntityDoctorAdapter.applyPatch(config: draft, patch: patch)
                            detectBanner = "Applied fix for \(patch.slotLabel) — tap Save to keep changes."
                        }
                        pendingDoctorPatch = nil
                    }
                    Button("Cancel", role: .cancel) { pendingDoctorPatch = nil }
                } message: {
                    if let patch = pendingDoctorPatch {
                        Text("Replace missing '\(patch.fromEntityId)' with '\(patch.toEntityId)' (\(patch.candidateName))? (\(patch.reason))")
                    }
                }
            }
        }
    }

    private func fields(for cat: EntityEditorCategory) -> [EntityFieldBinding] {
        switch cat {
        case .energy:
            return [
                EntityFieldBinding(id: "pvPower", label: "Solar PV Power", domains: ["sensor"], get: { $0.pvPower }, set: { $0.pvPower = $1 }),
                EntityFieldBinding(id: "loadPower", label: "Home Load Power", domains: ["sensor"], get: { $0.loadPower }, set: { $0.loadPower = $1 }),
                EntityFieldBinding(id: "batteryPower", label: "Battery Power", domains: ["sensor"], get: { $0.batteryPower }, set: { $0.batteryPower = $1 }),
                EntityFieldBinding(id: "batterySoc", label: "Battery SoC (%)", domains: ["sensor"], get: { $0.batterySoc }, set: { $0.batterySoc = $1 }),
                EntityFieldBinding(id: "gridImportPower", label: "Grid Import Power", domains: ["sensor"], get: { $0.gridImportPower }, set: { $0.gridImportPower = $1 }),
                EntityFieldBinding(id: "gridExportPower", label: "Grid Export Power", domains: ["sensor"], get: { $0.gridExportPower }, set: { $0.gridExportPower = $1 }),
                EntityFieldBinding(id: "dailyPv", label: "Daily Solar (kWh)", domains: ["sensor"], get: { $0.dailyPv }, set: { $0.dailyPv = $1 }),
                EntityFieldBinding(id: "dailyLoad", label: "Daily Load (kWh)", domains: ["sensor"], get: { $0.dailyLoad }, set: { $0.dailyLoad = $1 }),
                EntityFieldBinding(id: "forecastToday", label: "Solar Forecast Today", domains: ["sensor"], get: { $0.forecastToday }, set: { $0.forecastToday = $1 }),
                EntityFieldBinding(id: "forecastTomorrow", label: "Solar Forecast Tomorrow", domains: ["sensor"], get: { $0.forecastTomorrow }, set: { $0.forecastTomorrow = $1 }),
            ]
        case .vehicles:
            return [
                EntityFieldBinding(id: "evBattery", label: "Primary EV Battery", domains: ["sensor"], get: { $0.evBatteryLevel }, set: { $0.evBatteryLevel = $1 }),
                EntityFieldBinding(id: "evRange", label: "Primary EV Range", domains: ["sensor"], get: { $0.evRange }, set: { $0.evRange = $1 }),
                EntityFieldBinding(id: "evCharging", label: "Primary EV Charging State", domains: ["binary_sensor", "sensor", "switch"], get: { $0.evCharging }, set: { $0.evCharging = $1 }),
                EntityFieldBinding(id: "evPower", label: "Primary EV Charge Power", domains: ["sensor"], get: { $0.evPower }, set: { $0.evPower = $1 }),
                EntityFieldBinding(id: "evLock", label: "Primary EV Lock", domains: ["lock"], get: { $0.evLock }, set: { $0.evLock = $1 }),
                EntityFieldBinding(id: "evClimate", label: "Primary EV Climate", domains: ["climate"], get: { $0.evClimate }, set: { $0.evClimate = $1 }),
            ]
        case .pool:
            return [
                EntityFieldBinding(id: "poolWaterTemp", label: "Pool Water Temp", domains: ["sensor"], get: { $0.poolWaterTemp }, set: { $0.poolWaterTemp = $1 }),
                EntityFieldBinding(id: "poolHeater", label: "Pool Heater", domains: ["climate", "switch", "water_heater"], get: { $0.poolHeater }, set: { $0.poolHeater = $1 }),
                EntityFieldBinding(id: "poolPump", label: "Pool Pump", domains: ["switch"], get: { $0.poolPump }, set: { $0.poolPump = $1 }),
                EntityFieldBinding(id: "poolLights", label: "Pool Lights", domains: ["light", "switch"], get: { $0.poolLights }, set: { $0.poolLights = $1 }),
                EntityFieldBinding(id: "poolJets", label: "Pool Jets", domains: ["switch"], get: { $0.poolJets }, set: { $0.poolJets = $1 }),
            ]
        case .appliances:
            return [
                EntityFieldBinding(id: "coffeeSwitch", label: "Coffee Machine Switch", domains: ["switch"], get: { $0.coffeeSwitch }, set: { $0.coffeeSwitch = $1 }),
                EntityFieldBinding(id: "washerStatus", label: "Washer Status / Phase", domains: ["sensor", "binary_sensor", "switch"], get: { $0.washerStatus }, set: { $0.washerStatus = $1 }),
                EntityFieldBinding(id: "dryerRunning", label: "Dryer Status", domains: ["binary_sensor", "sensor", "switch"], get: { $0.dryerRunning }, set: { $0.dryerRunning = $1 }),
                EntityFieldBinding(id: "dishwasherState", label: "Dishwasher State", domains: ["sensor", "binary_sensor", "switch"], get: { $0.dishwasherState }, set: { $0.dishwasherState = $1 }),
            ]
        case .weatherDoorbell:
            return [
                EntityFieldBinding(id: "weatherEntity", label: "Primary Weather Entity", domains: ["weather"], get: { $0.weatherEntity }, set: { $0.weatherEntity = $1 }),
                EntityFieldBinding(id: "aqiEntity", label: "Air Quality Index (AQI)", domains: ["sensor"], get: { $0.aqiEntity }, set: { $0.aqiEntity = $1 }),
                EntityFieldBinding(id: "doorbellCamera", label: "Doorbell Camera", domains: ["camera"], get: { $0.doorbellCamera }, set: { $0.doorbellCamera = $1 }),
                EntityFieldBinding(id: "doorbellTrigger", label: "Doorbell Ring Sensor", domains: ["binary_sensor", "event", "button"], get: { $0.doorbellTrigger }, set: { $0.doorbellTrigger = $1 }),
                EntityFieldBinding(id: "doorbellSpeaker", label: "Doorbell Speaker", domains: ["media_player"], get: { $0.doorbellSpeaker }, set: { $0.doorbellSpeaker = $1 }),
                EntityFieldBinding(id: "broadcastScript", label: "Voice Broadcast Script", domains: ["script"], get: { $0.broadcastScript }, set: { $0.broadcastScript = $1 }),
                EntityFieldBinding(id: "vacationModeEntity", label: "HA Vacation Mode Boolean", domains: ["input_boolean", "switch"], get: { $0.vacationModeEntity }, set: { $0.vacationModeEntity = $1 }),
            ]
        }
    }
}

private struct EntityChoiceSheet: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let title: String
    let domains: Set<String>
    let currentId: String
    let entities: [Entity]
    let onPick: (String) -> Void

    @State private var query = ""

    var body: some View {
        let filtered = entities
            .filter { domains.isEmpty || domains.contains($0.domain) }
            .filter { e in
                let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                return q.isEmpty || e.name.lowercased().contains(q) || e.id.lowercased().contains(q)
            }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }

        NavigationStack {
            List {
                Section {
                    TextField("Search entity name or ID…", text: $query)
                }
                if !currentId.isEmpty {
                    Section {
                        Button("Clear Mapping", role: .destructive) {
                            onPick("")
                            dismiss()
                        }
                    }
                }
                Section("Matching Entities (\(filtered.count))") {
                    ForEach(filtered) { ent in
                        Button {
                            onPick(ent.id)
                            dismiss()
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(ent.name)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                    Text("\(ent.id) · \(ent.state)")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.inkMuted)
                                }
                                Spacer()
                                if ent.id == currentId {
                                    Image(systemName: "checkmark.circle.fill")
                                        .foregroundStyle(t.accent)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
        }
    }
}

// MARK: - 2. Per-User Access & Parental Control Editor Sheet

struct UserAccessSettingsSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var policies: [UserAccessPolicy] = []
    @State private var editingPolicy: UserAccessPolicy?
    @State private var newUserName = ""
    @State private var newUserId = ""

    var body: some View {
        let people = app.haState.entities.values
            .filter { $0.domain == "person" }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }

        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("User Access Control", subtitle: "Restrict non-admin users to specific tabs, rooms, devices, or ergonomic mode")
                                if policies.isEmpty {
                                    Text("No custom access restrictions yet. Tap a person below or add a user to configure.")
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.inkMuted)
                                } else {
                                    ForEach(policies) { pol in
                                        HStack(spacing: 10) {
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(pol.displayName.isEmpty ? pol.userId : pol.displayName)
                                                    .font(WcFont.bodySmSemi)
                                                    .foregroundStyle(t.ink)
                                                Text(UserAccessControl.summarize(pol))
                                                    .font(WcFont.micro)
                                                    .foregroundStyle(t.inkMuted)
                                            }
                                            Spacer()
                                            WcChip("Edit", active: pol.enabled) {
                                                editingPolicy = pol
                                            }
                                            Button(role: .destructive) {
                                                policies.removeAll { $0.id == pol.id }
                                            } label: {
                                                Image(systemName: "trash").foregroundStyle(t.alert)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                        .padding(10)
                                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                    }
                                }
                            }
                        }

                        if !people.isEmpty {
                            WcCard(padding: 16) {
                                VStack(alignment: .leading, spacing: 10) {
                                    WcSectionHeader("Household People")
                                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                                        ForEach(people) { person in
                                            let uid = person.str("user_id") ?? ""
                                            let existing = policies.first {
                                                (!uid.isEmpty && $0.userId == uid) || $0.displayName.caseInsensitiveCompare(person.name) == .orderedSame
                                            }
                                            WcChip(person.name, symbol: "person.fill", active: existing?.enabled == true) {
                                                editingPolicy = existing ?? UserAccessPolicy(
                                                    userId: uid,
                                                    displayName: person.name,
                                                    enabled: true
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Add User Policy Manually")
                                TextField("HA Display Name", text: $newUserName)
                                    .textFieldStyle(.roundedBorder)
                                TextField("HA User ID (optional)", text: $newUserId)
                                    .textFieldStyle(.roundedBorder)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                WcChip("Create Access Rule", symbol: "plus.circle.fill", active: true) {
                                    let dn = newUserName.trimmingCharacters(in: .whitespacesAndNewlines)
                                    let uid = newUserId.trimmingCharacters(in: .whitespacesAndNewlines)
                                    guard !dn.isEmpty || !uid.isEmpty else { return }
                                    editingPolicy = UserAccessPolicy(userId: uid, displayName: dn.isEmpty ? uid : dn, enabled: true)
                                    newUserName = ""; newUserId = ""
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("User Permissions")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        app.updateEntityConfig { ec in
                            ec.userAccessPolicies = policies
                        }
                        Haptics.success()
                        dismiss()
                    }
                    .font(WcFont.bodySmSemi)
                }
            }
        }
        .onAppear {
            policies = app.config.entities.userAccessPolicies
        }
        .sheet(item: $editingPolicy) { target in
            SingleUserAccessEditorSheet(initial: target, areas: app.haState.areas) { updated in
                policies.removeAll { $0.id == updated.id || ($0.userId.isEmpty && $0.displayName == updated.displayName) }
                policies.append(updated)
            }
        }
    }
}

private struct SingleUserAccessEditorSheet: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let initial: UserAccessPolicy
    let areas: [Area]
    let onSave: (UserAccessPolicy) -> Void

    @State private var draft = UserAccessPolicy()

    var body: some View {
        NavigationStack {
            Form {
                Section("Account") {
                    Toggle("Enforce Restrictions", isOn: $draft.enabled)
                    TextField("Display Name", text: $draft.displayName)
                    TextField("HA User ID", text: $draft.userId)
                    Picker("Forced Ergonomic Mode", selection: $draft.uiMode) {
                        Text("Device Default").tag("")
                        Text("Simple Companion").tag(AppConfig.uiModeSimple)
                        Text("Senior Large").tag(AppConfig.uiModeSenior)
                    }
                    Toggle("Hide Exact Family GPS (Home/Away only)", isOn: $draft.hideExactGps)
                }

                Section("Allowed Spaces (Empty = All)") {
                    ForEach(ConsoleTab.allCases) { tab in
                        let sel = draft.allowedTabs.contains(where: { SpaceMigration.migrateTabKey($0) == tab.rawValue })
                        Toggle(tab.shortLabel, isOn: Binding(
                            get: { sel },
                            set: { on in
                                let subs = SpaceMigration.subViewsBySpace[tab.rawValue] ?? []
                                if on {
                                    var next = draft.allowedTabs.filter { SpaceMigration.migrateTabKey($0) != tab.rawValue }
                                    next.append(tab.rawValue)
                                    draft.allowedTabs = next
                                    let defaults = subs.filter { $0 != SpaceMigration.subviewNetwork }
                                    for sv in (defaults.isEmpty ? subs : defaults) where !draft.allowedSubViews.contains(sv) {
                                        draft.allowedSubViews.append(sv)
                                    }
                                    draft.schemaVersion = 2
                                } else {
                                    draft.allowedTabs.removeAll { SpaceMigration.migrateTabKey($0) == tab.rawValue }
                                    draft.allowedSubViews.removeAll { subs.contains($0) }
                                }
                            }
                        ))
                    }
                }

                let selectedSubs = ConsoleTab.allCases
                    .filter { t in
                        draft.allowedTabs.contains(where: { SpaceMigration.migrateTabKey($0) == t.rawValue }) &&
                            (SpaceMigration.subViewsBySpace[t.rawValue]?.count ?? 0) > 1
                    }
                    .flatMap { SpaceMigration.subViewsBySpace[$0.rawValue] ?? [] }
                    .filter { $0 != SpaceMigration.subviewOverview }
                if !selectedSubs.isEmpty {
                    Section("Sub-View Permissions") {
                        ForEach(selectedSubs, id: \.self) { sv in
                            let svOn = draft.allowedSubViews.contains(sv)
                            Toggle(sv.replacingOccurrences(of: "_", with: " ").capitalized, isOn: Binding(
                                get: { svOn },
                                set: { on in
                                    if on {
                                        if !draft.allowedSubViews.contains(sv) { draft.allowedSubViews.append(sv) }
                                    } else {
                                        draft.allowedSubViews.removeAll { $0 == sv }
                                    }
                                    draft.schemaVersion = 2
                                }
                            ))
                        }
                    }
                }

                Section("Allowed Rooms (Empty = All)") {
                    ForEach(areas) { area in
                        let sel = draft.allowedAreaIds.contains(area.id)
                        Toggle(area.name, isOn: Binding(
                            get: { sel },
                            set: { on in
                                if on {
                                    if !draft.allowedAreaIds.contains(area.id) { draft.allowedAreaIds.append(area.id) }
                                } else {
                                    draft.allowedAreaIds.removeAll { $0 == area.id }
                                }
                            }
                        ))
                    }
                }
            }
            .navigationTitle(draft.displayName.isEmpty ? "User Rule" : draft.displayName)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Apply") {
                        onSave(draft)
                        dismiss()
                    }
                }
            }
        }
        .onAppear { draft = initial }
    }
}

// MARK: - 3. Tariff & Tariff-Climate Editors

struct TariffConfigEditorSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var draft = TariffConfig()

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Currency & Presets")
                                WcFlowLayout(spacing: 6, lineSpacing: 6) {
                                    ForEach(["$", "A$", "£", "€", "NZ$", "C$"], id: \.self) { sym in
                                        WcChip(sym, active: draft.currencySymbol == sym) {
                                            draft.currencySymbol = sym
                                        }
                                    }
                                    ForEach(TariffPresets.all) { preset in
                                        WcChip(preset.label, active: draft.currencySymbol == preset.currencySymbol && draft.importWindows == preset.importWindows) {
                                            draft.currencySymbol = preset.currencySymbol
                                            draft.flatRate = preset.flatRate
                                            draft.feedInRate = preset.feedInRate
                                            draft.dailySupply = preset.dailySupply
                                            draft.useTou = preset.useTou
                                            draft.importWindows = preset.importWindows
                                            draft.exportWindows = preset.exportWindows
                                        }
                                    }
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Base Rates & Daily Supply")
                                ConfigStepperRow("Default Import Rate", valueText: String(format: "%@%.2f/kWh", draft.currencySymbol, draft.flatRate), onMinus: {
                                    draft.flatRate = max(0, (draft.flatRate - 0.02))
                                }, onPlus: {
                                    draft.flatRate = min(5, (draft.flatRate + 0.02))
                                })
                                ConfigStepperRow("Feed-In Export Rate", valueText: String(format: "%@%.2f/kWh", draft.currencySymbol, draft.feedInRate), onMinus: {
                                    draft.feedInRate = max(-1, (draft.feedInRate - 0.01))
                                }, onPlus: {
                                    draft.feedInRate = min(2, (draft.feedInRate + 0.01))
                                })
                                ConfigStepperRow("Daily Supply Charge", valueText: String(format: "%@%.2f/day", draft.currencySymbol, draft.dailySupply), onMinus: {
                                    draft.dailySupply = max(0, (draft.dailySupply - 0.05))
                                }, onPlus: {
                                    draft.dailySupply = min(10, (draft.dailySupply + 0.05))
                                })
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Import Windows (\(draft.importWindows.count))")
                                ForEach(draft.importWindows.indices, id: \.self) { idx in
                                    HStack(spacing: 8) {
                                        TextField("Label", text: $draft.importWindows[idx].label)
                                            .textFieldStyle(.roundedBorder)
                                        Text("\(draft.importWindows[idx].startHour)–\(draft.importWindows[idx].endHour)h")
                                            .font(WcFont.micro)
                                            .foregroundStyle(t.inkMuted)
                                        Stepper("", value: $draft.importWindows[idx].ratePerKwh, in: 0...5, step: 0.02)
                                            .labelsHidden()
                                        Text(String(format: "%.2f", draft.importWindows[idx].ratePerKwh))
                                            .font(WcFont.micro)
                                            .monospacedDigit()
                                        Button(role: .destructive) {
                                            draft.importWindows.remove(at: idx)
                                            draft.useTou = !draft.importWindows.isEmpty
                                        } label: {
                                            Image(systemName: "trash").foregroundStyle(t.alert)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                                WcChip("+ Add Window", symbol: "plus", active: true) {
                                    draft.importWindows.append(TariffWindow(label: "Period", startHour: 15, endHour: 21, ratePerKwh: 0.45))
                                    draft.useTou = true
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Electricity Tariffs")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        app.updateEntityConfig { $0.tariff = draft }
                        Haptics.success()
                        dismiss()
                    }
                }
            }
        }
        .onAppear { draft = app.config.entities.tariff }
    }
}

struct TariffClimateEditorSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var draft = TariffClimateConfig()

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 12) {
                        WcCard(padding: 16) {
                            let uPrefs = app.unitPrefs
                            VStack(spacing: 10) {
                                Toggle("Auto-shift during Peak tariffs", isOn: $draft.autoPeakShift).tint(t.amber)
                                ConfigStepperRow("Peak Shift Offset", valueText: HouseUnits.formatDeltaC(draft.peakShiftDeltaC, isFahrenheit: uPrefs.isFahrenheit), onMinus: {
                                    draft.peakShiftDeltaC = max(0.5, draft.peakShiftDeltaC - 0.5)
                                }, onPlus: {
                                    draft.peakShiftDeltaC = min(4.0, draft.peakShiftDeltaC + 0.5)
                                })
                                Toggle("Auto pre-condition on solar / free power", isOn: $draft.autoPrecondition).tint(t.accent2)
                                ConfigStepperRow("Pre-cool Target", valueText: HouseUnits.formatCanonicalTempC(draft.preCoolTargetC, prefs: uPrefs, decimals: 1), onMinus: {
                                    draft.preCoolTargetC = max(17.0, draft.preCoolTargetC - 0.5)
                                }, onPlus: {
                                    draft.preCoolTargetC = min(26.0, draft.preCoolTargetC + 0.5)
                                })
                                ConfigStepperRow("Pre-cool Outside Trigger", valueText: HouseUnits.formatCanonicalTempC(draft.preCoolOutsideThresholdC, prefs: uPrefs, decimals: 0), onMinus: {
                                    draft.preCoolOutsideThresholdC = max(20.0, draft.preCoolOutsideThresholdC - 1.0)
                                }, onPlus: {
                                    draft.preCoolOutsideThresholdC = min(38.0, draft.preCoolOutsideThresholdC + 1.0)
                                })
                                ConfigStepperRow("Pre-heat Target", valueText: HouseUnits.formatCanonicalTempC(draft.preHeatTargetC, prefs: uPrefs, decimals: 1), onMinus: {
                                    draft.preHeatTargetC = max(18.0, draft.preHeatTargetC - 0.5)
                                }, onPlus: {
                                    draft.preHeatTargetC = min(26.0, draft.preHeatTargetC + 0.5)
                                })
                                ConfigStepperRow("Pre-heat Outside Trigger", valueText: HouseUnits.formatCanonicalTempC(draft.preHeatOutsideThresholdC, prefs: uPrefs, decimals: 0), onMinus: {
                                    draft.preHeatOutsideThresholdC = max(0.0, draft.preHeatOutsideThresholdC - 1.0)
                                }, onPlus: {
                                    draft.preHeatOutsideThresholdC = min(22.0, draft.preHeatOutsideThresholdC + 1.0)
                                })
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Tariff Climate Rules")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        app.updateTariffClimateConfig(draft)
                        dismiss()
                    }
                }
            }
        }
        .onAppear { draft = app.config.entities.tariffClimate }
    }
}

// MARK: - 4. Living Mode Config Sheets (Departure, Pets, Kids, Renter, SubMeters, Choreography)

struct DepartureArrivalEditorSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var draft = DepartureArrivalConfig()

    var body: some View {
        let lights = app.haState.entities.values.filter { $0.domain == "light" }.sorted { $0.name < $1.name }
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 12) {
                        WcCard(padding: 16) {
                            VStack(spacing: 10) {
                                Toggle("Open doors & locks", isOn: $draft.checkOpenDoors).tint(t.accent)
                                Toggle("Safety plugs", isOn: $draft.checkSafetyPlugs).tint(t.accent)
                                Toggle("Active climate zones", isOn: $draft.checkActiveClimate).tint(t.accent)
                                Toggle("Rain warning", isOn: $draft.checkRainForecast).tint(t.accent)
                                Toggle("Low EV range alert", isOn: $draft.checkEvRange).tint(t.accent)
                                ConfigStepperRow("Min EV Range", valueText: "\(draft.minEvRangeKm) km", onMinus: {
                                    draft.minEvRangeKm = max(20, draft.minEvRangeKm - 10)
                                }, onPlus: {
                                    draft.minEvRangeKm = min(300, draft.minEvRangeKm + 10)
                                })
                                Toggle("Quiet pathway on late arrival", isOn: $draft.autoLatePathway).tint(t.accent)
                                ConfigStepperRow("Late Window Start", valueText: String(format: "%02d:00", draft.lateArrivalStartHour), onMinus: {
                                    draft.lateArrivalStartHour = (draft.lateArrivalStartHour + 23) % 24
                                }, onPlus: {
                                    draft.lateArrivalStartHour = (draft.lateArrivalStartHour + 1) % 24
                                })
                                MultiEntityChipPicker(title: "Late Pathway Lights", selectedIds: $draft.pathwayLightIds, candidates: lights)
                                MultiEntityChipPicker(title: "First-Home Welcome Lights", selectedIds: $draft.welcomeLightIds, candidates: lights)
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Pre-Flight & Arrival")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { app.updateEntityConfig { $0.departureArrival = draft }; dismiss() }
                }
            }
        }
        .onAppear { draft = app.config.entities.departureArrival }
    }
}

struct PetGuardianEditorSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var draft = PetGuardianConfig()

    var body: some View {
        let lights = app.haState.entities.values.filter { $0.domain == "light" }.sorted { $0.name < $1.name }
        let cams = app.haState.entities.values.filter { $0.domain == "camera" }.sorted { $0.name < $1.name }
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 12) {
                        WcCard(padding: 16) {
                            let uPrefs = app.unitPrefs
                            VStack(alignment: .leading, spacing: 10) {
                                Toggle("Enable Pet Guardian", isOn: $draft.enabled).tint(t.accent2)
                                TextField("Pet names", text: $draft.petNames).textFieldStyle(.roundedBorder)
                                Toggle("Auto-arm when away", isOn: $draft.autoArmWhenAway).tint(t.accent)
                                ConfigStepperRow("Max Safe Temp", valueText: HouseUnits.formatCanonicalTempC(draft.maxSafeTempC, prefs: uPrefs, decimals: 0), onMinus: {
                                    draft.maxSafeTempC = max(draft.minSafeTempC + 2, draft.maxSafeTempC - 1)
                                }, onPlus: {
                                    draft.maxSafeTempC = min(36, draft.maxSafeTempC + 1)
                                })
                                ConfigStepperRow("Min Safe Temp", valueText: HouseUnits.formatCanonicalTempC(draft.minSafeTempC, prefs: uPrefs, decimals: 0), onMinus: {
                                    draft.minSafeTempC = max(8, draft.minSafeTempC - 1)
                                }, onPlus: {
                                    draft.minSafeTempC = min(draft.maxSafeTempC - 2, draft.minSafeTempC + 1)
                                })
                                Toggle("Auto-recover HVAC", isOn: $draft.autoRecoverClimate).tint(t.amber)
                                SingleEntityChipPicker(title: "Sunset Lamp", selectedId: $draft.sunsetLightEntityId, candidates: lights, emptyLabel: "None")
                                SingleEntityChipPicker(title: "Pet Camera", selectedId: $draft.petCameraId, candidates: cams, emptyLabel: "None")
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Pet Guardian")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { app.updateEntityConfig { $0.petGuardian = draft }; dismiss() }
                }
            }
        }
        .onAppear { draft = app.config.entities.petGuardian }
    }
}

struct KidRoutinesEditorSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var routines: [KidRoutine] = []
    @State private var newName = ""
    @State private var newKind = "morning"

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Routines (\(routines.count))")
                                ForEach(routines.indices, id: \.self) { idx in
                                    VStack(alignment: .leading, spacing: 6) {
                                        HStack {
                                            TextField("Routine name", text: $routines[idx].name).textFieldStyle(.roundedBorder)
                                            Toggle("", isOn: $routines[idx].enabled).labelsHidden()
                                            Button(role: .destructive) { routines.remove(at: idx) } label: {
                                                Image(systemName: "trash").foregroundStyle(t.alert)
                                            }.buttonStyle(.plain)
                                        }
                                        HStack {
                                            TextField("Start (HH:MM)", text: $routines[idx].windowStartHhMm).textFieldStyle(.roundedBorder)
                                            TextField("Target (HH:MM)", text: $routines[idx].targetTimeHhMm).textFieldStyle(.roundedBorder)
                                        }
                                        ForEach(routines[idx].steps.indices, id: \.self) { sIdx in
                                            HStack {
                                                TextField("Step", text: $routines[idx].steps[sIdx].title).textFieldStyle(.roundedBorder)
                                                Button(role: .destructive) { routines[idx].steps.remove(at: sIdx) } label: {
                                                    Image(systemName: "minus.circle").foregroundStyle(t.inkDim)
                                                }.buttonStyle(.plain)
                                            }
                                        }
                                        WcChip("+ Add Step") {
                                            routines[idx].steps.append(
                                                KidRoutineStep(id: "s_\(Int64(Date().timeIntervalSince1970 * 1000))", title: "New Step")
                                            )
                                        }
                                    }
                                    .padding(10)
                                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 8) {
                                TextField("New routine title", text: $newName).textFieldStyle(.roundedBorder)
                                Picker("Kind", selection: $newKind) {
                                    Text("Morning").tag("morning")
                                    Text("Bedtime").tag("bedtime")
                                }.pickerStyle(.segmented)
                                WcChip("+ Add Kid Routine", symbol: "plus", active: true) {
                                    let title = newName.trimmingCharacters(in: .whitespacesAndNewlines)
                                    routines.append(KidRoutine(
                                        id: "kid_\(Int64(Date().timeIntervalSince1970 * 1000))",
                                        name: title.isEmpty ? "Morning Launch" : title,
                                        kind: newKind,
                                        steps: [KidRoutineStep(id: "s1", title: "Brush Teeth")]
                                    ))
                                    newName = ""
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Kids' Routines")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { app.updateEntityConfig { $0.kidRoutines = routines }; dismiss() }
                }
            }
        }
        .onAppear { routines = app.config.entities.kidRoutines }
    }
}

struct RenterEditorSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var draft = RenterConfig()

    var body: some View {
        let switches = app.haState.entities.values.filter { $0.domain == "switch" }.sorted { $0.name < $1.name }
        let tempSensors = app.haState.entities.values.filter { $0.domain == "sensor" && ($0.str("device_class") == "temperature" || $0.id.contains("temp")) }.sorted { $0.name < $1.name }

        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        WcCard(padding: 16) {
                            Toggle("Show live running cost per plug", isOn: $draft.showPlugCosts).tint(t.accent)
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Safety Plug Rules (\(draft.safetyPlugs.count))")
                                ForEach(draft.safetyPlugs.indices, id: \.self) { idx in
                                    VStack(alignment: .leading, spacing: 6) {
                                        HStack {
                                            Text(draft.safetyPlugs[idx].label.isEmpty ? draft.safetyPlugs[idx].entityId : draft.safetyPlugs[idx].label)
                                                .font(WcFont.bodySmSemi)
                                            Spacer()
                                            Button(role: .destructive) { draft.safetyPlugs.remove(at: idx) } label: {
                                                Image(systemName: "trash").foregroundStyle(t.alert)
                                            }.buttonStyle(.plain)
                                        }
                                        Stepper("Max \(draft.safetyPlugs[idx].maxMinutesOn) min", value: $draft.safetyPlugs[idx].maxMinutesOn, in: 15...480, step: 15)
                                        Toggle("Auto-shutoff when timer expires", isOn: $draft.safetyPlugs[idx].autoShutoff).tint(t.alert)
                                    }
                                    .padding(10)
                                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                }
                                if let firstSw = switches.first {
                                    WcChip("+ Guard \(firstSw.name)", symbol: "plus", active: true) {
                                        let nextSw = switches.first { s in !draft.safetyPlugs.contains { $0.entityId == s.id } } ?? firstSw
                                        draft.safetyPlugs.append(SafetyPlugRule(entityId: nextSw.id, label: nextSw.name))
                                    }
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            let uPrefs = app.unitPrefs
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Virtual Thermostats (\(draft.virtualThermostats.count))")
                                ForEach(draft.virtualThermostats.indices, id: \.self) { idx in
                                    VStack(alignment: .leading, spacing: 6) {
                                        HStack {
                                            TextField("Name", text: $draft.virtualThermostats[idx].name).textFieldStyle(.roundedBorder)
                                            Button(role: .destructive) { draft.virtualThermostats.remove(at: idx) } label: {
                                                Image(systemName: "trash").foregroundStyle(t.alert)
                                            }.buttonStyle(.plain)
                                        }
                                        ConfigStepperRow("Target", valueText: HouseUnits.formatCanonicalTempC(draft.virtualThermostats[idx].targetTempC, prefs: uPrefs, decimals: 1), onMinus: {
                                            draft.virtualThermostats[idx].targetTempC = max(15, draft.virtualThermostats[idx].targetTempC - 0.5)
                                        }, onPlus: {
                                            draft.virtualThermostats[idx].targetTempC = min(28, draft.virtualThermostats[idx].targetTempC + 0.5)
                                        })
                                    }
                                    .padding(10)
                                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                }
                                if let sw = switches.first, let ts = tempSensors.first {
                                    WcChip("+ Add Virtual Thermostat", symbol: "plus", active: true) {
                                        draft.virtualThermostats.append(VirtualThermostatConfig(
                                            id: "vt_\(Int64(Date().timeIntervalSince1970 * 1000))",
                                            name: "\(sw.name) Thermostat",
                                            switchEntityId: sw.id,
                                            tempSensorEntityId: ts.id
                                        ))
                                    }
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Renter Plugs & Thermostats")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { app.updateEntityConfig { $0.renter = draft }; dismiss() }
                }
            }
        }
        .onAppear { draft = app.config.entities.renter }
    }
}

struct SubMetersEditorSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var draft = SharedLivingConfig()

    var body: some View {
        let energySensors = app.haState.entities.values.filter {
            $0.domain == "sensor" && ["energy", "power"].contains($0.str("device_class") ?? "")
        }.sorted { $0.name < $1.name }

        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 12) {
                        WcCard(padding: 16) {
                            Toggle("Enable Share-House Queues & Cost Split", isOn: $draft.enabled).tint(t.accent)
                        }
                        ForEach(draft.subMeters.indices, id: \.self) { idx in
                            WcCard(padding: 16) {
                                VStack(alignment: .leading, spacing: 8) {
                                    HStack {
                                        TextField("Zone / Suite name", text: $draft.subMeters[idx].name).textFieldStyle(.roundedBorder)
                                        Button(role: .destructive) { draft.subMeters.remove(at: idx) } label: {
                                            Image(systemName: "trash").foregroundStyle(t.alert)
                                        }.buttonStyle(.plain)
                                    }
                                    ConfigStepperRow("Daily Budget", valueText: draft.subMeters[idx].dailyBudget <= 0 ? "Off" : String(format: "%.1f kWh/d", draft.subMeters[idx].dailyBudget), onMinus: {
                                        draft.subMeters[idx].dailyBudget = max(0, draft.subMeters[idx].dailyBudget - 1)
                                    }, onPlus: {
                                        draft.subMeters[idx].dailyBudget = min(100, draft.subMeters[idx].dailyBudget + 1)
                                    })
                                    MultiEntityChipPicker(title: "Sensors", selectedIds: $draft.subMeters[idx].entityIds, candidates: energySensors)
                                }
                            }
                        }
                        WcChip("+ Add Sub-Meter Zone", symbol: "plus", active: true) {
                            draft.enabled = true
                            draft.subMeters.append(SubMeterGroup(id: "sub_\(Int64(Date().timeIntervalSince1970 * 1000))", name: "Granny Flat"))
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Share-House Sub-Meters")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { app.updateEntityConfig { $0.sharedLiving = draft }; dismiss() }
                }
            }
        }
        .onAppear { draft = app.config.entities.sharedLiving }
    }
}

struct ChoreographyLivingEditorSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var choreo = ChoreographyConfig()
    @State private var life = LifeEventModesConfig()
    @State private var fridge = FridgeBoardConfig()

    var body: some View {
        let players = app.haState.entities.values.filter { $0.domain == "media_player" }.sorted { $0.name < $1.name }
        let cams = app.haState.entities.values.filter { $0.domain == "camera" }.sorted { $0.name < $1.name }
        let switches = app.haState.entities.values.filter { $0.domain == "switch" || $0.domain == "light" }.sorted { $0.name < $1.name }
        let lights = app.haState.entities.values.filter { $0.domain == "light" }.sorted { $0.name < $1.name }
        let todos = app.haState.entities.values.filter { $0.domain == "todo" }.sorted { $0.name < $1.name }

        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(spacing: 12) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Movie Night Dim & TV Doorbell PiP")
                                Toggle("Auto-dim on playback", isOn: $choreo.movieDimEnabled).tint(t.accent)
                                SingleEntityChipPicker(title: "Cinema Player", selectedId: $choreo.movieMediaPlayerId, candidates: players, emptyLabel: "Auto-detect TV")
                                ConfigStepperRow("Dim Brightness", valueText: "\(choreo.movieDimBrightnessPct)%", onMinus: {
                                    choreo.movieDimBrightnessPct = max(5, choreo.movieDimBrightnessPct - 5)
                                }, onPlus: {
                                    choreo.movieDimBrightnessPct = min(60, choreo.movieDimBrightnessPct + 5)
                                })
                                ConfigStepperRow("Pause Pathway Glow", valueText: "\(choreo.pausePathwayBrightnessPct)%", onMinus: {
                                    choreo.pausePathwayBrightnessPct = max(10, choreo.pausePathwayBrightnessPct - 5)
                                }, onPlus: {
                                    choreo.pausePathwayBrightnessPct = min(80, choreo.pausePathwayBrightnessPct + 5)
                                })
                                Toggle("Show TV Doorbell PiP", isOn: $choreo.tvDoorbellPipEnabled).tint(t.accent)
                                SingleEntityChipPicker(title: "TV PiP Camera", selectedId: $choreo.tvPipCameraEntityId, candidates: cams, emptyLabel: "Default doorbell")
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Focus Mode & Kitchen Fridge List")
                                Toggle("Auto-detect storm alerts", isOn: $life.stormAutoDetect).tint(t.accent)
                                SingleEntityChipPicker(title: "Work Focus Desk Plug", selectedId: $life.focusOfficePlugId, candidates: switches, emptyLabel: "None")
                                SingleEntityChipPicker(title: "On-Air Light", selectedId: $life.focusOnAirLightId, candidates: lights, emptyLabel: "None")
                                SingleEntityChipPicker(title: "Shopping List (todo.*)", selectedId: $fridge.todoEntityId, candidates: todos, emptyLabel: "Auto-detect")
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Choreography & Scene Entities")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        app.updateEntityConfig { ec in
                            ec.choreography = choreo
                            ec.lifeEventModes = life
                            ec.fridgeBoard = fridge
                        }
                        dismiss()
                    }
                }
            }
        }
        .onAppear {
            choreo = app.config.entities.choreography
            life = app.config.entities.lifeEventModes
            fridge = app.config.entities.fridgeBoard
        }
    }
}
