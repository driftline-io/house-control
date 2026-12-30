import SwiftUI
import WatchKit
import HouseCore

/// Main Apple Watch Hub: status glance, primary hold-to-confirm lock, active timers,
/// 1-tap scenes, and deep links to Rooms, Climate, EV, Energy, Security, Family & Assist.
struct WatchHomeView: View {
    @Environment(WatchAppModel.self) private var model

    private var statusColor: Color {
        switch model.haState.link {
        case .online: return .green
        case .connecting: return .yellow
        case .offline: return .red
        }
    }

    var body: some View {
        List {
            // Compact Live Header
            Section {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Circle()
                            .fill(statusColor)
                            .frame(width: 7, height: 7)
                        Text(model.homeName)
                            .font(.headline)
                            .lineLimit(1)
                    }
                    HStack(spacing: 8) {
                        if let t = model.indoorTempC {
                            Label(HouseUnits.formatCanonicalTempC(t, prefs: model.unitPrefs, includeUnit: false), systemImage: "thermometer.medium")
                                .font(.caption2)
                                .foregroundStyle(.cyan)
                        }
                        if !model.isRestrictedSession,
                           let soc = model.energySnapshot.soc ?? model.snapshot.batterySoc {
                            Label("\(Int(soc.rounded()))%", systemImage: "bolt.batteryblock.fill")
                                .font(.caption2)
                                .foregroundStyle(.green)
                        }
                        if model.isFreePower {
                            Text("FREE")
                                .font(.system(size: 9, weight: .bold))
                                .foregroundStyle(.black)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(Capsule().fill(.green))
                        }
                    }
                    if !model.livingRoomGlanceLine.isEmpty {
                        Text(model.livingRoomGlanceLine)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                .listRowBackground(Color.clear)
            }

            // Coordinated HA Brain Alert Calls
            WatchAlertCallsSection()

            // Doorbell Quick Reply Alert (from iPhone relay or live doorbell trigger entity)
            let hasCoordDoorbell = model.activeAlertCalls.contains { $0.preset == "doorbell" }
            let dbTrigId = model.config.entities.doorbellTrigger
            let liveRing = !dbTrigId.isEmpty && ["on", "detected", "ringing"].contains(model.visibleEntities[dbTrigId]?.state.lowercased() ?? "")
            let freshDb = model.doorbellAlertAt.map { Date().timeIntervalSince($0) < 120.0 } ?? false
            if !hasCoordDoorbell && !model.isRestrictedSession && (freshDb || liveRing) {
                Section("Doorbell Ringing · \(model.doorbellAlertTitle ?? "Front Door")") {
                    let replies = model.doorbellAlertReplies.isEmpty
                        ? (model.config.entities.doorbellQuickReplies.isEmpty
                            ? ["Just a moment — coming now!", "Please leave it at the door, thanks!"]
                            : model.config.entities.doorbellQuickReplies)
                        : model.doorbellAlertReplies
                    ForEach(replies.prefix(3), id: \.self) { msg in
                        Button {
                            model.sendDoorbellQuickReply(msg)
                        } label: {
                            Label(msg, systemImage: "bubble.left.and.text.bubble.right.fill")
                                .font(.caption2)
                                .foregroundStyle(.cyan)
                        }
                    }
                    if freshDb {
                        Button("Dismiss") {
                            model.dismissDoorbellAlert()
                        }
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                    }
                }
            }

            // Primary Lock Quick Action (1-tap Lock, Hold-to-Confirm Unlock)
            if !model.isRestrictedSession, model.isTabAllowed("Security"), let lock = model.locks.first {
                Section {
                    if lock.state == "locked" {
                        WatchHoldToConfirmRow(
                            title: "Unlock \(lock.name)",
                            subtitle: "Locked · Hold to unlock",
                            systemImage: "lock.fill",
                            tint: .green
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

            // Active Timers Glance
            if !model.activeTimers.isEmpty {
                Section("Timers") {
                    ForEach(model.activeTimers, id: \.id) { timer in
                        HStack {
                            Image(systemName: "timer")
                                .foregroundStyle(.yellow)
                            Text(timer.label)
                                .font(.caption)
                                .lineLimit(1)
                            Spacer()
                            Text(timer.remaining)
                                .font(.caption.monospacedDigit().weight(.semibold))
                                .foregroundStyle(.yellow)
                        }
                    }
                }
            }

            // Core Navigation Hubs
            Section("Controls") {
                NavigationLink(value: WatchRoute.rooms) {
                    let lit = model.allLitLightIds.count
                    WatchNavRow(
                        title: "Rooms & Lights",
                        subtitle: lit > 0 ? "\(lit) lit · \(model.areaSummaries.count) rooms" : "\(model.areaSummaries.count) rooms",
                        symbol: "lightbulb.fill",
                        tint: lit > 0 ? .yellow : .cyan
                    )
                }

                if !model.houseClimates.isEmpty && model.isTabAllowed("Climate") {
                    NavigationLink(value: WatchRoute.climate) {
                        let active = model.houseClimates.filter { $0.state != "off" }.count
                        WatchNavRow(
                            title: "Climate",
                            subtitle: active > 0 ? "\(active) running" : (model.indoorTempC.map { "Avg \(HouseUnits.formatCanonicalTempC($0, prefs: model.unitPrefs, includeUnit: false))" } ?? "All off"),
                            symbol: "thermometer.snowflake",
                            tint: .cyan
                        )
                    }
                }

                if !model.isLockedDown && !model.vehicles.isEmpty && model.isTabAllowed("Vehicles") {
                    NavigationLink(value: WatchRoute.ev) {
                        let ev = model.vehicles[0]
                        let sub = [
                            ev.batteryPct.map { "\(Int($0.rounded()))%" },
                            ev.rangeKm.map {
                                let rKm = HouseUnits.distanceToKm($0, unit: ev.rangeUnit, haDefaultIsMiles: model.unitPrefs.isImperialDistance && ev.rangeUnit.isEmpty)
                                return HouseUnits.formatDistanceKm(rKm, imperial: model.unitPrefs.isImperialDistance)
                            },
                            ev.stateLabel,
                        ].compactMap { $0 }.joined(separator: " · ")
                        WatchNavRow(
                            title: ev.name,
                            subtitle: sub,
                            symbol: "car.fill",
                            tint: ev.stateLabel == "Charging" ? .green : .cyan
                        )
                    }
                }

                if !model.isLockedDown && model.isTabAllowed("Energy") &&
                    (model.energySnapshot.hasAnyData || model.snapshot.batterySoc != nil || model.snapshot.solarKw != nil) {
                    NavigationLink(value: WatchRoute.energy) {
                        let soc = model.energySnapshot.soc ?? model.snapshot.batterySoc
                        let sol = model.energySnapshot.solarKw ?? model.snapshot.solarKw
                        let sub = [
                            soc.map { "Bat \(Int($0.rounded()))%" },
                            sol.map { "Sol \(EnergySnapshot.formatPowerKw($0))" },
                        ].compactMap { $0 }.joined(separator: " · ")
                        WatchNavRow(
                            title: "Energy",
                            subtitle: sub.isEmpty ? "Live power flow" : sub,
                            symbol: "bolt.fill",
                            tint: .green
                        )
                    }
                }

                if !model.isLockedDown && model.isTabAllowed("Security") {
                    NavigationLink(value: WatchRoute.security) {
                        let unlocked = model.locks.filter { $0.state != "locked" }.count
                        let sub = unlocked > 0
                            ? "\(unlocked) unlocked"
                            : (!model.openDoorsAndWindows.isEmpty ? "\(model.openDoorsAndWindows.count) open" : "Secure")
                        WatchNavRow(
                            title: "Security",
                            subtitle: sub,
                            symbol: "shield.lefthalf.filled",
                            tint: (unlocked > 0 || !model.openDoorsAndWindows.isEmpty) ? .red : .green
                        )
                    }
                }

                if model.isTabAllowed("Family") {
                    NavigationLink(value: WatchRoute.family) {
                        let homeCount = model.familyMembers.filter(\.isHome).count
                        WatchNavRow(
                            title: model.isRestrictedSession ? "Family" : "Family & Assist",
                            subtitle: model.familyMembers.isEmpty ? "Presence & voice" : "\(homeCount) at home",
                            symbol: "person.2.fill",
                            tint: .purple
                        )
                    }
                }
            }

            // Quick Scenes & All Lights Off
            if !model.isRestrictedSession && (!model.allLitLightIds.isEmpty || !model.scenes.isEmpty) {
                Section("Quick Scenes") {
                    if !model.allLitLightIds.isEmpty {
                        Button {
                            WKInterfaceDevice.current().play(.success)
                            model.callService(
                                domain: "light",
                                service: "turn_off",
                                entityIds: model.allLitLightIds,
                                successToast: "Lights off"
                            )
                        } label: {
                            Label("All Lights Off (\(model.allLitLightIds.count))", systemImage: "power")
                                .foregroundStyle(.yellow)
                        }
                    }
                    ForEach(model.scenes.prefix(5)) { scene in
                        Button {
                            WKInterfaceDevice.current().play(.click)
                            model.callService(
                                domain: "scene",
                                service: "turn_on",
                                entityIds: [scene.id],
                                successToast: scene.name
                            )
                        } label: {
                            Label(scene.name, systemImage: "sparkles")
                                .foregroundStyle(.purple)
                        }
                    }
                }
            }

            Section {
                NavigationLink(value: WatchRoute.setup) {
                    WatchNavRow(
                        title: "Sync & Connection",
                        subtitle: model.haState.currentUser?.name ?? "iPhone Sync",
                        symbol: "gearshape.fill",
                        tint: .secondary
                    )
                }
            }
        }
        .navigationTitle("House")
    }
}

struct WatchNavRow: View {
    let title: String
    let subtitle: String
    let symbol: String
    let tint: Color

    var body: some View {
        HStack(spacing: 9) {
            Image(systemName: symbol)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: 22)
            VStack(alignment: .leading, spacing: 1) {
                Text(title)
                    .font(.footnote.weight(.semibold))
                    .lineLimit(1)
                if !subtitle.isEmpty {
                    Text(subtitle)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
        }
    }
}
