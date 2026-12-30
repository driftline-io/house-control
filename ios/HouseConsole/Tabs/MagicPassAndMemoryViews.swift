import CoreImage.CIFilterBuiltins
import HouseCore
import SwiftUI
import UIKit

/// SwiftUI parity sheets for Guest Magic Passes and House Memory / Hub-Synced Home Dossier.
struct MagicPassIssuerSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var draft = HouseV28ParityModels.MagicPassDraft()
    @State private var selectedAreas: Set<String> = []
    @State private var issuedUrl: String?
    @State private var activePasses: [(id: String, label: String, role: String)] = []
    @State private var statusText: String?
    @State private var busy = false

    var body: some View {
        NavigationStack {
            List {
                Section("New Magic Pass") {
                    TextField("Guest label", text: $draft.label)
                    Picker("Role", selection: $draft.role) {
                        Text("Guest").tag("guest")
                        Text("Sitter").tag("sitter")
                        Text("Short Stay").tag("str")
                    }
                    Picker("Duration", selection: $draft.durationHours) {
                        Text("4h").tag(4); Text("12h").tag(12); Text("24h").tag(24); Text("3d").tag(72); Text("7d").tag(168)
                    }
                    Stepper(
                        "Min Temp: \(HouseUnits.formatCanonicalTempC(draft.tempMinC, prefs: app.unitPrefs, decimals: 0))",
                        value: Binding(
                            get: { draft.tempMinC },
                            set: { draft.tempMinC = HouseV28ParityModels.clampMagicPassTempRange(minC: $0, maxC: draft.tempMaxC).minC }
                        ),
                        in: 16...27, step: 1
                    )
                    Stepper(
                        "Max Temp: \(HouseUnits.formatCanonicalTempC(draft.tempMaxC, prefs: app.unitPrefs, decimals: 0))",
                        value: Binding(
                            get: { draft.tempMaxC },
                            set: { draft.tempMaxC = HouseV28ParityModels.clampMagicPassTempRange(minC: draft.tempMinC, maxC: $0).maxC }
                        ),
                        in: 17...28, step: 1
                    )
                    ForEach(app.visibleAreas.prefix(8), id: \.id) { area in
                        Toggle(area.name, isOn: Binding(
                            get: { selectedAreas.contains(area.id) },
                            set: { if $0 { selectedAreas.insert(area.id) } else { selectedAreas.remove(area.id) } }
                        ))
                    }
                    Button(busy ? "Issuing…" : "Issue Magic Pass") { Task { await issuePass() } }
                        .disabled(busy)
                }

                if let url = issuedUrl {
                    Section("Share Pass") {
                        if let img = makeQr(url) {
                            Image(uiImage: img).interpolation(.none).resizable().frame(width: 150, height: 150)
                                .padding(8).background(Color.white).clipShape(RoundedRectangle(cornerRadius: 12))
                                .frame(maxWidth: .infinity)
                        }
                        HStack {
                            Button("Copy Link") {
                                UIPasteboard.general.setItems([[UIPasteboard.typeAutomatic: url]], options: [.localOnly: true])
                                statusText = "Pass link copied."
                            }
                            Spacer()
                            ShareLink(item: url) { Label("Share", systemImage: "square.and.arrow.up") }
                        }
                    }
                }

                if !activePasses.isEmpty {
                    Section("Active Passes (\(activePasses.count))") {
                        ForEach(activePasses, id: \.id) { p in
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(p.label).font(WcFont.bodyMedium)
                                    Text(p.role.capitalized).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                }
                                Spacer()
                                Button("Revoke", role: .destructive) { Task { await revokePass(p.id) } }
                            }
                        }
                    }
                }

                if let statusText { Section { Text(statusText).font(WcFont.bodySm).foregroundStyle(t.inkMuted) } }
            }
            .navigationTitle("Magic Pass")
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } } }
            .task { await loadPasses() }
        }
    }

    private func makeQr(_ text: String) -> UIImage? {
        let f = CIFilter.qrCodeGenerator()
        f.message = Data(text.utf8)
        guard let out = f.outputImage else { return nil }
        let scaled = out.transformed(by: CGAffineTransform(scaleX: 7, y: 7))
        guard let cg = CIContext().createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cg)
    }

    private func loadPasses() async {
        guard let res = try? await app.ha.call("house_control/list_magic_passes"),
              let arr = res["magic_passes"]?.arrayValue else { return }
        activePasses = arr.compactMap { o in
            guard let id = o["pass_id"]?.stringValue, o["revoked"]?.boolValue != true, o["checked_out"]?.boolValue != true else { return nil }
            return (id: id, label: o["label"]?.stringValue ?? "Pass", role: o["role"]?.stringValue ?? "guest")
        }
    }

    private func issuePass() async {
        let areas = selectedAreas.isEmpty ? app.visibleAreas.prefix(2).map(\.id) : Array(selectedAreas)
        guard !areas.isEmpty else { statusText = "Select at least one room."; return }
        busy = true; defer { busy = false }
        let label = draft.label.trimmingCharacters(in: .whitespaces).isEmpty ? "Guest" : draft.label
        let spec: JSONObject = [
            "role": .string(draft.role),
            "label": .string(label),
            "duration_hours": .int(Int64(draft.durationHours)),
            "temp_min_c": .double(draft.tempMinC),
            "temp_max_c": .double(draft.tempMaxC),
            "area_ids": .array(areas.map { .string($0) }),
            "checkout_sweep": .bool(true),
        ]
        do {
            let res = try await app.ha.call("house_control/issue_magic_pass", extra: ["spec": .object(spec)])
            let tok = res["token"]?.stringValue ?? ""
            let base = app.config.haRemoteUrl.isEmpty ? app.config.haLocalUrl : app.config.haRemoteUrl
            issuedUrl = tok.isEmpty ? nil : "\(base.trimmingCharacters(in: CharacterSet(charactersIn: "/")))/api/house_control/magic/\(tok)"
            statusText = "Magic Pass issued."
            await loadPasses()
        } catch {
            statusText = "Could not issue pass: \(error.localizedDescription)"
        }
    }

    private func revokePass(_ id: String) async {
        _ = try? await app.ha.call("house_control/revoke_magic_pass", extra: ["pass_id": .string(id)])
        await loadPasses()
    }
}

struct HouseMemoryAndDossierSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var events: [HouseV28ParityModels.MemoryStoryItem] = []
    @State private var waterNote = ""
    @State private var filterNote = ""
    @State private var breakerNote = ""
    @State private var statusText: String?

    var body: some View {
        NavigationStack {
            List {
                Section("While You Were Out") {
                    if events.isEmpty {
                        Text("Quiet period — no recent events recorded.").font(WcFont.bodySm).foregroundStyle(t.inkMuted)
                    } else {
                        ForEach(events) { item in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(item.title).font(WcFont.bodyMedium).foregroundStyle(t.ink)
                                Text("\(item.category) · \(item.detail)").font(WcFont.micro).foregroundStyle(t.inkMuted)
                            }
                        }
                    }
                }
                Section("Home Dossier (No PINs / Passwords)") {
                    TextField("Water main / valve location", text: $waterNote).disabled(!app.haState.isAdmin)
                    TextField("HVAC / fridge filter size", text: $filterNote).disabled(!app.haState.isAdmin)
                    TextField("Breaker panel / appliance notes", text: $breakerNote).disabled(!app.haState.isAdmin)
                    if app.haState.isAdmin {
                        Button("Sync Dossier to Home Assistant") { Task { await saveDossier() } }
                    }
                }
                if let statusText { Section { Text(statusText).font(WcFont.bodySm).foregroundStyle(t.inkMuted) } }
            }
            .navigationTitle("House Memory")
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } } }
            .task { await loadAll() }
        }
    }

    private func loadAll() async {
        let sinceMs = Int64((Date().timeIntervalSince1970 - 12 * 3600) * 1000)
        if let res = try? await app.ha.call("house_control/while_you_were_out", extra: ["since_ms": .int(sinceMs), "limit": .int(12)]),
           let arr = res["events"]?.arrayValue {
            events = arr.map { o in
                let eid = o["entity_id"]?.stringValue ?? ""
                let kind = (o["kind"]?.stringValue ?? "event").capitalized
                let known = app.haState.entities[eid]?.name
                return HouseV28ParityModels.MemoryStoryItem(
                    tsMs: o["ts_ms"]?.int64Value ?? 0,
                    category: kind,
                    title: HouseV28ParityModels.friendlyEntityTitle(entityId: eid, knownName: known, fallback: kind),
                    detail: "\(o["actor"]?.stringValue ?? "") · \(o["status"]?.stringValue ?? "")",
                    entityId: eid.isEmpty ? nil : eid
                )
            }
        }
        if let dRes = try? await app.ha.call("house_control/get_home_dossier"),
           let dObj = dRes["dossier"]?.objectValue {
            let mapped = dObj.compactMapValues { $0.stringValue }
            let clean = HouseV28ParityModels.sanitizeDossierFields(mapped)
            waterNote = clean["water_note"] ?? ""
            filterNote = clean["filter_note"] ?? ""
            breakerNote = clean["breaker_note"] ?? ""
        }
    }

    private func saveDossier() async {
        let raw = ["water_note": waterNote, "filter_note": filterNote, "breaker_note": breakerNote]
        let clean = HouseV28ParityModels.sanitizeDossierFields(raw)
        guard clean.count == raw.count else {
            statusText = "Remove PINs, passwords, or tokens before saving."
            return
        }
        do {
            _ = try await app.ha.call(
                "house_control/save_home_dossier",
                extra: ["dossier": .object(clean.mapValues { .string($0) })]
            )
            statusText = "Home Dossier synced."
        } catch {
            statusText = "Could not sync dossier: \(error.localizedDescription)"
        }
    }
}
