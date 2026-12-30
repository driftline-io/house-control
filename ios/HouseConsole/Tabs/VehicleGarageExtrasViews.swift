import SwiftUI
import HouseCore

/// Mixed-powertrain garage extras on iOS: parked-spot pin (with Apple Maps link & BT name),
/// service/registration/insurance reminders, and manual car onboarding sheet.
struct VehicleGarageExtrasCard: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.openURL) private var openURL
    let vehicle: VehicleSnapshot
    let canEdit: Bool
    let onSave: (EvConfig) -> Void

    @State private var showEdit = false

    private var meta: EvGarageMeta { vehicle.garageMeta ?? EvGarageMeta() }
    private var reminders: [VehicleReminderItem] {
        VehicleGarageReminders.evaluateReminders(meta: meta, currentOdometerKm: vehicle.odometerRaw)
    }

    var body: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Maintenance & Parked Spot") {
                    if !meta.licensePlate.isEmpty {
                        StatusBadge(text: meta.licensePlate, color: t.inkMuted)
                    }
                }

                // Parked Spot Pin
                VStack(alignment: .leading, spacing: 6) {
                    let hasPin = meta.parkedLat != nil && meta.parkedLon != nil
                    HStack(spacing: 8) {
                        Image(systemName: hasPin ? "mappin.circle.fill" : "mappin.slash.circle")
                            .foregroundStyle(hasPin ? t.accent : t.inkMuted)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(hasPin ? "Parked spot pinned" : "No parked spot pinned")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                            let age = VehicleGarageReminders.formatParkedAge(parkedAtMs: meta.parkedAtMs)
                            let sub = [age.isEmpty ? nil : age, meta.parkedNote.isEmpty ? nil : meta.parkedNote, meta.bluetoothDeviceName.isEmpty ? nil : "BT: \(meta.bluetoothDeviceName)"]
                                .compactMap { $0 }.joined(separator: " · ")
                            Text(sub.isEmpty ? "Add your car's Bluetooth name or pin manually" : sub)
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    if hasPin, let lat = meta.parkedLat, let lon = meta.parkedLon {
                        HStack(spacing: 8) {
                            WcChip("Open in Maps", symbol: "map.fill", active: true, activeColor: t.accent) {
                                if let url = VehicleGarageReminders.buildAppleMapsURL(lat: lat, lon: lon, label: vehicle.name) {
                                    openURL(url)
                                }
                            }
                            if canEdit {
                                WcChip("Clear Pin", symbol: "xmark", active: false, activeColor: t.inkMuted) {
                                    var next = meta
                                    next.parkedLat = nil; next.parkedLon = nil; next.parkedAtMs = 0; next.parkedNote = ""
                                    var cfg = vehicle.config; cfg.garage = next; onSave(cfg)
                                }
                            }
                        }
                    }
                }
                .padding(12)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))

                // Reminders
                if reminders.isEmpty {
                    Text("No service, registration, or insurance reminders set.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                } else {
                    ForEach(reminders) { item in
                        let col: Color = item.urgency == .overdue ? t.alert : (item.urgency == .dueSoon ? t.amber : t.accent2)
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(item.label).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                Text(item.detail).font(WcFont.micro).foregroundStyle(col)
                            }
                            Spacer()
                        }
                        .padding(10)
                        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(col.opacity(0.12)))
                    }
                }

                if canEdit {
                    WcChip("Edit Reminders & Car Info", symbol: "pencil", active: false, activeColor: t.accent) {
                        showEdit = true
                    }
                }
            }
        }
        .sheet(isPresented: $showEdit) {
            EditGarageMetaSheet(title: "\(vehicle.name) · Care", initial: meta) { updated in
                var cfg = vehicle.config; cfg.garage = updated; onSave(cfg)
            }
        }
    }
}

struct EditGarageMetaSheet: View {
    @Environment(\.dismiss) private var dismiss
    let title: String
    @State var draft: EvGarageMeta
    let onSave: (EvGarageMeta) -> Void

    @State private var odoText: String
    @State private var svcKmText: String

    init(title: String, initial: EvGarageMeta, onSave: @escaping (EvGarageMeta) -> Void) {
        self.title = title
        _draft = State(initialValue: initial)
        _odoText = State(initialValue: initial.manualOdometerKm.map { String(Int($0.rounded())) } ?? "")
        _svcKmText = State(initialValue: initial.serviceDueOdometerKm.map { String(Int($0.rounded())) } ?? "")
        self.onSave = onSave
    }

    var body: some View {
        NavigationStack {
            Form {
                Picker("Powertrain", selection: $draft.powertrain) {
                    Text("EV").tag("ev")
                    Text("Hybrid").tag("phev")
                    Text("Gas").tag("ice")
                }
                TextField("License Plate", text: $draft.licensePlate)
                TextField("Car Bluetooth Name", text: $draft.bluetoothDeviceName)
                TextField("Parked Spot Note", text: $draft.parkedNote)
                TextField("Manual Odometer (km)", text: $odoText).keyboardType(.numberPad)
                TextField("Service Due (YYYY-MM-DD)", text: $draft.serviceDueDateIso)
                TextField("Service Due Odometer (km)", text: $svcKmText).keyboardType(.numberPad)
                TextField("Registration Due (YYYY-MM-DD)", text: $draft.regoDueDateIso)
                TextField("Insurance Due (YYYY-MM-DD)", text: $draft.insuranceDueDateIso)
            }
            .navigationTitle(title)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        draft.manualOdometerKm = Double(odoText.trimmingCharacters(in: .whitespaces))
                        draft.serviceDueOdometerKm = Double(svcKmText.trimmingCharacters(in: .whitespaces))
                        onSave(draft)
                        dismiss()
                    }
                }
            }
        }
    }
}

struct AddManualVehicleSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var subtitle = ""
    @State private var powertrain = "ice"
    @State private var plate = ""
    @State private var btName = ""
    @State private var odoText = ""
    @State private var svcDate = ""
    @State private var regoDate = ""
    let onAdd: (EvConfig) -> Void

    var body: some View {
        NavigationStack {
            Form {
                TextField("Car Name (e.g. Family SUV)", text: $name)
                TextField("Make / Model (optional)", text: $subtitle)
                Picker("Powertrain", selection: $powertrain) {
                    Text("Gas").tag("ice")
                    Text("Hybrid").tag("phev")
                    Text("EV").tag("ev")
                }
                TextField("License Plate", text: $plate)
                TextField("Car Bluetooth Name", text: $btName)
                TextField("Current Odometer (km)", text: $odoText).keyboardType(.numberPad)
                TextField("Next Service Date (YYYY-MM-DD)", text: $svcDate)
                TextField("Registration Due (YYYY-MM-DD)", text: $regoDate)
            }
            .navigationTitle("Add Manual Car")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Add") {
                        onAdd(EvConfig(
                            name: name.trimmingCharacters(in: .whitespaces),
                            subtitle: subtitle.trimmingCharacters(in: .whitespaces),
                            garage: EvGarageMeta(
                                powertrain: powertrain, manualOnly: true,
                                licensePlate: plate.trimmingCharacters(in: .whitespaces),
                                bluetoothDeviceName: btName.trimmingCharacters(in: .whitespaces),
                                manualOdometerKm: Double(odoText.trimmingCharacters(in: .whitespaces)),
                                serviceDueDateIso: svcDate.trimmingCharacters(in: .whitespaces),
                                regoDueDateIso: regoDate.trimmingCharacters(in: .whitespaces)
                            )
                        ))
                        dismiss()
                    }
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }
}
