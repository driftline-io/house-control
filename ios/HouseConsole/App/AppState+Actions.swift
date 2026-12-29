import CoreLocation
import Foundation
import Observation
import SwiftUI
import UIKit
import UserNotifications
import WebKit
import WidgetKit
import HouseCore
#if canImport(ActivityKit)
import ActivityKit
#endif

extension AppState {
    // MARK: - Command Receipts & TLS Pins

    func recordReceipt(entityId: String, domain: String, service: String, label: String, undoService: String? = nil) -> String {
        let rid = UUID().uuidString
        let item = CommandReceipt(id: rid, entityId: entityId, domain: domain, service: service, label: label, undoService: undoService, status: .sending)
        recentReceipts = CommandReceiptTracker.record(recentReceipts, receipt: item)
        return rid
    }

    func finishReceipt(_ id: String, ok: Bool) {
        recentReceipts = CommandReceiptTracker.mark(recentReceipts, id: id, status: ok ? .confirmed : .failed)
    }

    func dismissReceipt(_ id: String) {
        recentReceipts = CommandReceiptTracker.dismiss(recentReceipts, id: id)
    }

    func saveTlsPin(hostPort: String, sha256Hex: String) {
        tlsPins = tlsPinStore.savePin(hostPort: hostPort, sha256Hex: sha256Hex)
    }

    func removeTlsPin(hostPort: String) {
        tlsPins = tlsPinStore.removePin(hostPort: hostPort)
    }

    // MARK: - Entity Controls

    func toggleEntity(_ entity: Entity) {
        guard entity.available else { return }
        Haptics.light()
        recordTouch(entity.id)
        Task {
            switch entity.domain {
            case "light", "switch", "fan", "input_boolean":
                let svc = entity.isOn ? "turn_off" : "turn_on"
                let undo = entity.isOn ? "turn_on" : "turn_off"
                let rid = recordReceipt(entityId: entity.id, domain: entity.domain, service: svc, label: "\(entity.name) \(entity.isOn ? "off" : "on")", undoService: undo)
                let ok = (try? await ha.callService(domain: entity.domain, service: svc, entityId: entity.id)) != nil
                finishReceipt(rid, ok: ok)
            case "lock":
                let svc = entity.state == "locked" ? "unlock" : "lock"
                let rid = recordReceipt(entityId: entity.id, domain: "lock", service: svc, label: "\(entity.name) \(svc)")
                let ok = (try? await ha.callService(domain: "lock", service: svc, entityId: entity.id)) != nil
                finishReceipt(rid, ok: ok)
            case "cover":
                let isOpen = entity.state == "open" || entity.state == "opening"
                let svc = isOpen ? "close_cover" : "open_cover"
                let rid = recordReceipt(entityId: entity.id, domain: "cover", service: svc, label: "\(entity.name) \(isOpen ? "close" : "open")", undoService: isOpen ? "open_cover" : "close_cover")
                let ok = (try? await ha.callService(domain: "cover", service: svc, entityId: entity.id)) != nil
                finishReceipt(rid, ok: ok)
            case "scene", "script":
                try? await ha.callService(domain: entity.domain, service: "turn_on", entityId: entity.id)
            case "button", "input_button":
                try? await ha.callService(domain: entity.domain, service: "press", entityId: entity.id)
            case "climate":
                let svc = entity.state == "off" ? "turn_on" : "turn_off"
                let rid = recordReceipt(entityId: entity.id, domain: "climate", service: svc, label: "\(entity.name) \(entity.state == "off" ? "on" : "off")")
                let ok = (try? await ha.callService(domain: "climate", service: svc, entityId: entity.id)) != nil
                finishReceipt(rid, ok: ok)
            default:
                break
            }
        }
    }

    func setLightBrightness(_ entity: Entity, pct: Int) {
        let clamped = min(max(pct, 1), 100)
        recordTouch(entity.id)
        let rid = recordReceipt(entityId: entity.id, domain: "light", service: "turn_on", label: "\(entity.name) \(clamped)%", undoService: "turn_off")
        Task {
            let ok = (try? await ha.callService(
                domain: "light",
                service: "turn_on",
                entityId: entity.id,
                data: ["brightness_pct": .int(Int64(clamped))]
            )) != nil
            finishReceipt(rid, ok: ok)
        }
    }

    func setLightData(_ entity: Entity, data: JSONObject) {
        Haptics.light()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(
                domain: "light",
                service: "turn_on",
                entityId: entity.id,
                data: data
            )
        }
    }

    func sendLightCall(service: String, lights: [Entity], data: JSONObject = [:], transitionSec: Int = 0) {
        let targets = lights.filter(\.available)
        guard !targets.isEmpty else { return }
        Haptics.light()
        let ids = targets.map(\.id)
        for id in ids { recordTouch(id) }
        let payload = LightDynamics.withTransition(data, transitionSec: transitionSec)
        Task {
            try? await ha.callService(domain: "light", service: service, entityIds: ids, data: payload)
        }
    }

    func setRoomLights(roomName: String, lightIds: [String], turnOn: Bool) {
        guard !lightIds.isEmpty else { return }
        Haptics.medium()
        let current = lightIds.compactMap { haState.entities[$0] }
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(current))
        for id in lightIds { recordTouch(id) }
        Task {
            try? await ha.callService(
                domain: "light",
                service: turnOn ? "turn_on" : "turn_off",
                entityIds: lightIds
            )
        }
        if !turnOn && current.contains(where: \.isOn) {
            offerUndo(label: "\(roomName) lights off", restoreCalls: restore)
        }
    }

    func turnOffAllLights() {
        let onLights = allIndividualLights.filter(\.isOn)
        guard !onLights.isEmpty else { return }
        Haptics.medium()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(onLights))
        let ids = onLights.map(\.id)
        Task {
            try? await ha.callService(domain: "light", service: "turn_off", entityIds: ids)
        }
        offerUndo(label: "\(ids.count) lights off", restoreCalls: restore)
    }

    func setRedactHardwareIds(_ enabled: Bool) {
        configStore.update { $0.redactHardwareIds = enabled }
        config = configStore.current
    }

    func setMotionLevel(_ level: String) {
        configStore.update { $0.motionLevel = level }
        config = configStore.current
    }

    func ringLostPhone(personName: String, notifyService: String) async -> Bool {
        do {
            _ = try await ha.ringLostPhone(notifyService: notifyService)
            showToast("Ringing \(personName)'s phone")
            return true
        } catch {
            showToast("Could not ring \(personName)'s phone: \(error.localizedDescription)")
            return false
        }
    }

    func setGroupLightsBrightness(label: String, lights: [Entity], pct: Int) {
        let targets = DomainHelpers.lightGroupBrightnessTargets(lights)
        guard !targets.isEmpty else { return }
        let clamped = min(max(pct, 1), 100)
        Haptics.light()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(targets))
        let ids = targets.map(\.id)
        for id in ids { recordTouch(id) }
        Task {
            try? await ha.callService(
                domain: "light",
                service: "turn_on",
                entityIds: ids,
                data: ["brightness_pct": .int(Int64(clamped))]
            )
        }
        offerUndo(label: "\(label): \(clamped)%", restoreCalls: restore)
    }

    func applyLightScenePreset(
        label: String,
        lights: [Entity],
        preset: DomainHelpers.LightScenePresetSpec,
        preferLitOnly: Bool
    ) {
        let targets = DomainHelpers.lightGroupPresetTargets(lights, preferLitOnly: preferLitOnly)
        guard !targets.isEmpty else { return }
        var grouped: [String: ([String], JSONObject)] = [:]
        var affected: [Entity] = []
        for l in targets {
            guard let payload = DomainHelpers.lightPresetPayload(for: l, preset: preset) else { continue }
            affected.append(l)
            let key = payload.keys.sorted().map { "\($0)=\(payload[$0]!)" }.joined(separator: ";")
            if var existing = grouped[key] {
                existing.0.append(l.id)
                grouped[key] = existing
            } else {
                grouped[key] = ([l.id], payload)
            }
        }
        guard !affected.isEmpty else { return }
        Haptics.medium()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(affected))
        for l in affected { recordTouch(l.id) }
        let batches = Array(grouped.values)
        Task {
            for (ids, payload) in batches {
                try? await ha.callService(domain: "light", service: "turn_on", entityIds: ids, data: payload)
            }
        }
        offerUndo(label: "\(label) · \(preset.label)", restoreCalls: restore)
    }

    func setGroupLightsKelvin(label: String, lights: [Entity], kelvin: Int) {
        let targets = DomainHelpers.lightGroupPresetTargets(lights, preferLitOnly: true)
            .filter { DomainHelpers.lightSupportsColorTemp($0) }
        guard !targets.isEmpty else { return }
        Haptics.light()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(targets))
        var byKelvin: [Int: [String]] = [:]
        for l in targets {
            recordTouch(l.id)
            let minK = l.int("min_color_temp_kelvin") ?? 2200
            let maxK = max(l.int("max_color_temp_kelvin") ?? 6500, minK)
            let clamped = min(max(kelvin, minK), maxK)
            byKelvin[clamped, default: []].append(l.id)
        }
        let batches = byKelvin
        Task {
            for (k, ids) in batches {
                try? await ha.callService(
                    domain: "light",
                    service: "turn_on",
                    entityIds: ids,
                    data: ["color_temp_kelvin": .int(Int64(k))]
                )
            }
        }
        offerUndo(label: "\(label) · \(kelvin)K", restoreCalls: restore)
    }

    func setGroupLightsRGB(label: String, lights: [Entity], rgb: [Int]) {
        let targets = DomainHelpers.lightGroupPresetTargets(lights, preferLitOnly: true)
            .filter { DomainHelpers.lightSupportsRGB($0) }
        guard !targets.isEmpty else { return }
        Haptics.light()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(targets))
        let ids = targets.map(\.id)
        for id in ids { recordTouch(id) }
        let payload: JSONObject = ["rgb_color": .array(rgb.map { .int(Int64($0)) })]
        Task {
            try? await ha.callService(domain: "light", service: "turn_on", entityIds: ids, data: payload)
        }
        offerUndo(label: "\(label) colour", restoreCalls: restore)
    }

    func activateHaScene(_ scene: Entity) {
        Haptics.medium()
        Task {
            try? await ha.callService(domain: "scene", service: "turn_on", entityId: scene.id)
        }
    }

    func setClimateMode(_ entity: Entity, mode: String) {
        Haptics.light()
        recordTouch(entity.id)
        if mode.caseInsensitiveCompare("off") == .orderedSame {
            clearClimateOverrideEntry(entity.id)
        }
        let rid = recordReceipt(entityId: entity.id, domain: "climate", service: "set_hvac_mode", label: "\(entity.name) → \(mode)")
        Task {
            let ok = (try? await ha.callService(
                domain: "climate",
                service: "set_hvac_mode",
                entityId: entity.id,
                data: ["hvac_mode": .string(mode)]
            )) != nil
            finishReceipt(rid, ok: ok)
        }
    }

    func setClimateTemp(_ entity: Entity, temp: Double) {
        Haptics.selection()
        recordTouch(entity.id)
        let rounded = (temp * 2.0).rounded() / 2.0
        Task {
            try? await ha.callService(
                domain: "climate",
                service: "set_temperature",
                entityId: entity.id,
                data: ["temperature": .double(rounded)]
            )
        }
    }

    func setClimateFanMode(_ entity: Entity, fanMode: String) {
        Haptics.selection()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(
                domain: "climate",
                service: "set_fan_mode",
                entityId: entity.id,
                data: ["fan_mode": .string(fanMode)]
            )
        }
    }

    func setClimatePreset(_ entity: Entity, preset: String) {
        Haptics.selection()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(
                domain: "climate",
                service: "set_preset_mode",
                entityId: entity.id,
                data: ["preset_mode": .string(preset)]
            )
        }
    }

    func turnOffAllClimates() {
        let active = houseClimates.filter { $0.available && $0.state != "off" }
        guard !active.isEmpty else {
            showToast("All air conditioners are already off")
            return
        }
        Haptics.medium()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(active))
        let ids = active.map(\.id)
        let idSet = Set(ids)
        if config.entities.climateOverrides.contains(where: { idSet.contains($0.entityId) }) {
            updateEntityConfigAndSync { ec in
                ec.climateOverrides.removeAll { idSet.contains($0.entityId) }
            }
        }
        for id in ids { recordTouch(id) }
        Task {
            try? await ha.callService(
                domain: "climate",
                service: "set_hvac_mode",
                entityIds: ids,
                data: ["hvac_mode": .string("off")]
            )
        }
        offerUndo(label: "\(ids.count) climate zones off", restoreCalls: restore)
    }

    // MARK: - Climate Intelligence (Timed Overrides, Mould Risk, Tariff Advisor)

    var activeClimateOverrides: [ClimateOverride] {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        return ClimateIntelligence.activeOverrides(config.entities.climateOverrides, nowMs: nowMs)
    }

    func activeClimateOverride(for entityId: String) -> ClimateOverride? {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        return ClimateIntelligence.activeOverrideFor(entityId, in: config.entities.climateOverrides, nowMs: nowMs)
    }

    var useHaBrain: Bool { haState.haBrainActive && config.preferHaBrain }

    func setPreferHaBrain(_ enabled: Bool) {
        configStore.update { $0.preferHaBrain = enabled }
        config = configStore.current
    }

    func updateEntityConfigAndSync(_ mutate: @escaping (inout EntityConfig) -> Void) {
        let prevPromises = configStore.current.entities.promises
        let prevThermostats = configStore.current.entities.renter.virtualThermostats
        configStore.update { cfg in
            mutate(&cfg.entities)
        }
        config = configStore.current
        if haState.isAdmin {
            let nextPromises = configStore.current.entities.promises
            let nextThermostats = configStore.current.entities.renter.virtualThermostats
            let shouldSyncBrain = useHaBrain && (nextPromises != prevPromises || nextThermostats != prevThermostats)
            Task { [weak self] in
                guard let self else { return }
                _ = await self.pushSharedConfig()
                if shouldSyncBrain {
                    await self.ha.syncHaBrainRules(promises: nextPromises, thermostats: nextThermostats)
                }
            }
        }
    }

    func saveEntityConfig(_ next: EntityConfig) {
        updateEntityConfigAndSync { ec in
            ec = next
        }
        config = configStore.current
    }

    func updateEntityConfig(_ mutate: @escaping (inout EntityConfig) -> Void) {
        updateEntityConfigAndSync(mutate)
        config = configStore.current
    }

    func setOtaUrl(_ rawUrl: String) {
        let normalized = AppConfig.normalizeUrl(rawUrl, defaultHttps: true)
        configStore.update { cur in
            cur.otaUrl = normalized
        }
        config = configStore.current
        if haState.isAdmin {
            Task { [weak self] in
                _ = await self?.pushSharedConfig()
            }
        }
    }

    func clearClimateOverrideEntry(_ entityId: String) {
        guard config.entities.climateOverrides.contains(where: { $0.entityId == entityId }) else { return }
        updateEntityConfigAndSync { ec in
            ec.climateOverrides.removeAll { $0.entityId == entityId }
        }
    }

    func startClimateOverrideLoop() {
        climateOverrideTask?.cancel()
        climateOverrideTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 15_000_000_000)
                guard !Task.isCancelled, let self else { break }
                guard self.haState.link == .online else { continue }
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                let expired = ClimateIntelligence.expiredOverrides(self.config.entities.climateOverrides, nowMs: nowMs)
                if !expired.isEmpty {
                    let expPairs = Set(expired.map { "\($0.entityId):\($0.untilMs)" })
                    self.updateEntityConfigAndSync { ec in
                        ec.climateOverrides.removeAll { expPairs.contains("\($0.entityId):\($0.untilMs)") }
                    }
                    let restoreCalls = expired.flatMap { ClimateIntelligence.buildRestoreCalls($0) }
                    if !restoreCalls.isEmpty {
                        await self.ha.executeServiceCalls(restoreCalls)
                    }
                }
                if self.haState.isAdmin && !self.useHaBrain {
                    let vts = HousingModesEngine.evaluateVirtualThermostats(self.config.entities.renter.virtualThermostats, entities: self.haState.entities)
                    let vtCalls = vts.compactMap(\.pendingCall)
                    if !vtCalls.isEmpty {
                        await self.ha.executeServiceCalls(vtCalls)
                    }
                    let curPromises = self.config.entities.promises
                    let due = curPromises.filter { p in
                        switch p.triggerKind {
                        case "at_time": return p.triggerAtMs > 0 && p.triggerAtMs <= nowMs
                        case "sunset": return self.haState.entities["sun.sun"]?.state.lowercased() == "below_horizon"
                        case "everyone_away":
                            let people = EntityResolver.people(entities: self.haState.entities)
                            return !people.isEmpty && people.allSatisfy { $0.state.lowercased() != "home" }
                        case "entity_state":
                            guard !p.triggerConditionEntity.isEmpty else { return false }
                            return self.haState.entities[p.triggerConditionEntity]?.state.caseInsensitiveCompare(p.triggerConditionState) == .orderedSame
                        default: return false
                        }
                    }
                    if !due.isEmpty {
                        let dueIds = Set(due.map(\.id))
                        self.updateEntityConfigAndSync { ec in
                            ec.promises.removeAll { dueIds.contains($0.id) }
                        }
                        for p in due where !p.notifyOnly && !p.domain.isEmpty && !p.service.isEmpty {
                            let dataObj: JSONObject = (try? JSONDecoder().decode(JSONValue.self, from: Data(p.serviceDataJson.utf8)).objectValue) ?? [:]
                            try? await self.ha.callService(domain: p.domain, service: p.service, entityId: p.entityId, data: dataObj)
                        }
                    }
                }
            }
        }
    }

    func applyClimateOverridePlans(_ plans: [ClimateIntelligence.OverridePlan], undoLabel: String) {
        guard !plans.isEmpty else { return }
        Haptics.medium()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let before = plans.compactMap { haState.entities[$0.override.entityId] }
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(before))
        let newIds = Set(plans.map(\.override.entityId))
        let newOverrides = plans.map(\.override)
        updateEntityConfigAndSync { ec in
            ec.climateOverrides = ec.climateOverrides.filter { $0.untilMs > nowMs && !newIds.contains($0.entityId) } + newOverrides
        }
        let calls = plans.flatMap(\.calls)
        if !calls.isEmpty {
            Task { await ha.executeServiceCalls(calls) }
        }
        if !restore.isEmpty {
            offerUndo(label: undoLabel, restoreCalls: restore)
        } else {
            showToast(undoLabel)
        }
    }

    func startClimateOverride(_ entity: Entity, kind: String, durationMinutes: Int) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let haF = haState.homeUnitSystem.isFahrenheit
        let outsideC = EntityResolver.currentWeatherTempC(config: config, entities: haState.entities, haIsFahrenheit: haF)
        let existing = ClimateIntelligence.activeOverrideFor(entity.id, in: config.entities.climateOverrides, nowMs: nowMs)
        guard let plan = ClimateIntelligence.buildOverridePlan(
            entity: entity,
            outsideTempC: outsideC,
            kind: kind,
            durationMinutes: durationMinutes,
            nowMs: nowMs,
            existingOverride: existing,
            haIsFahrenheit: haF,
            unitPrefs: unitPrefs
        ) else { return }
        recordTouch(entity.id)
        applyClimateOverridePlans([plan], undoLabel: plan.summary)
    }

    func extendClimateOverride(_ entityId: String, addMinutes: Int) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let maxUntil = nowMs + Int64(12 * 3_600_000)
        Haptics.selection()
        updateEntityConfigAndSync { ec in
            for idx in ec.climateOverrides.indices {
                if ec.climateOverrides[idx].entityId == entityId && ec.climateOverrides[idx].untilMs > nowMs {
                    ec.climateOverrides[idx].untilMs = min(ec.climateOverrides[idx].untilMs + Int64(addMinutes) * 60_000, maxUntil)
                }
            }
        }
    }

    func cancelClimateTimer(_ timerId: String) {
        Haptics.light()
        Task {
            do {
                try await ha.callService(domain: "timer", service: "cancel", entityId: timerId)
                showToast("Auto-off timer cancelled")
            } catch {
                showToast("Could not cancel timer: \(error.localizedDescription)")
            }
        }
    }

    func cancelClimateOverride(_ entityId: String) {
        guard let ov = config.entities.climateOverrides.first(where: { $0.entityId == entityId }) else { return }
        Haptics.light()
        updateEntityConfigAndSync { ec in
            ec.climateOverrides.removeAll { $0.entityId == entityId }
        }
        if ov.kind != ClimateIntelligence.kindAutoOff {
            let restoreCalls = ClimateIntelligence.buildRestoreCalls(ov)
            executeServiceCalls(restoreCalls, undoLabel: "Reverted \(ov.zoneName)")
        } else {
            showToast("Cancelled auto-off for \(ov.zoneName)")
        }
    }

    func applyTariffClimateAdvice(_ advice: ClimateIntelligence.TariffClimateAdvice) {
        applyClimateOverridePlans(advice.plans, undoLabel: advice.title)
    }

    func revertTariffClimateAdvice(_ advice: ClimateIntelligence.TariffClimateAdvice) {
        let targetKind = advice.isPeakShift ? ClimateIntelligence.kindPeakShift : ClimateIntelligence.kindPrecondition
        let matching = config.entities.climateOverrides.filter { $0.kind == targetKind }
        guard !matching.isEmpty else { return }
        Haptics.light()
        updateEntityConfigAndSync { ec in
            ec.climateOverrides.removeAll { $0.kind == targetKind }
        }
        let restoreCalls = matching.flatMap { ClimateIntelligence.buildRestoreCalls($0) }
        executeServiceCalls(restoreCalls, undoLabel: "Reverted \(advice.badge.lowercased())")
    }

    func updateTariffClimateConfig(_ next: TariffClimateConfig) {
        Haptics.selection()
        updateEntityConfigAndSync { ec in
            ec.tariffClimate = next
        }
    }

    func mitigateMouldRisk(_ risk: ClimateIntelligence.RoomMouldRisk, preferDry: Bool) {
        if !preferDry, let call = ClimateIntelligence.buildExhaustOnCall(risk) {
            executeServiceCalls([call], undoLabel: "\(risk.areaName): Exhaust on")
            return
        }
        if let plan = ClimateIntelligence.buildDryOverrideForRisk(
            risk,
            entities: haState.entities,
            activeOverrides: config.entities.climateOverrides,
            durationMinutes: 60,
            haIsFahrenheit: haState.homeUnitSystem.isFahrenheit,
            unitPrefs: unitPrefs
        ) {
            applyClimateOverridePlans([plan], undoLabel: "\(risk.areaName): Dry 1h")
        } else if let call = ClimateIntelligence.buildExhaustOnCall(risk) {
            executeServiceCalls([call], undoLabel: "\(risk.areaName): Exhaust on")
        }
    }

    func controlCover(_ entity: Entity, service: String) {
        Haptics.light()
        recordTouch(entity.id)
        let undo: String? = service == "open_cover" ? "close_cover" : (service == "close_cover" ? "open_cover" : nil)
        let rid = recordReceipt(entityId: entity.id, domain: "cover", service: service, label: "\(entity.name) \(service.replacingOccurrences(of: "_cover", with: ""))", undoService: undo)
        Task {
            let ok = (try? await ha.callService(domain: "cover", service: service, entityId: entity.id)) != nil
            finishReceipt(rid, ok: ok)
        }
    }

    func setCoverPosition(_ entity: Entity, position: Int) {
        let clamped = min(max(position, 0), 100)
        Haptics.selection()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(
                domain: "cover",
                service: "set_cover_position",
                entityId: entity.id,
                data: ["position": .int(Int64(clamped))]
            )
        }
    }

    func setAllCovers(open: Bool) {
        let covers = open
            ? houseCovers.filter { !DomainHelpers.coverRequiresHoldToOpen($0) }
            : houseCovers
        guard !covers.isEmpty else {
            if open && !houseCovers.isEmpty {
                showToast("Open garage/entry doors individually to confirm")
            }
            return
        }
        Haptics.medium()
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(covers))
        let ids = covers.map(\.id)
        for id in ids { recordTouch(id) }
        Task {
            try? await ha.callService(
                domain: "cover",
                service: open ? "open_cover" : "close_cover",
                entityIds: ids
            )
        }
        offerUndo(label: open ? "Opened all blinds" : "Closed all blinds", restoreCalls: restore)
    }

    func setFanPercentage(_ entity: Entity, pct: Int) {
        let clamped = min(max(pct, 0), 100)
        recordTouch(entity.id)
        Task {
            if clamped == 0 {
                try? await ha.callService(domain: "fan", service: "turn_off", entityId: entity.id)
            } else {
                try? await ha.callService(
                    domain: "fan",
                    service: "set_percentage",
                    entityId: entity.id,
                    data: ["percentage": .int(Int64(clamped))]
                )
            }
        }
    }

    func controlVacuum(_ entity: Entity, service: String) {
        Haptics.medium()
        recordTouch(entity.id)
        Task {
            try? await ha.callService(domain: "vacuum", service: service, entityId: entity.id)
        }
    }

    func pressButton(_ entityId: String) {
        guard let e = haState.entities[entityId] else { return }
        Haptics.light()
        recordTouch(entityId)
        Task {
            try? await ha.callService(domain: e.domain, service: "press", entityId: entityId)
        }
    }

    func setNumber(_ entityId: String, value: Double) {
        guard let e = haState.entities[entityId] else { return }
        Haptics.selection()
        recordTouch(entityId)
        Task {
            try? await ha.callService(
                domain: e.domain,
                service: "set_value",
                entityId: entityId,
                data: ["value": .double(value)]
            )
        }
    }

    func toggleById(_ entityId: String) {
        guard let entity = haState.entities[entityId] else { return }
        toggleEntity(entity)
    }

    func setFamilyMemberPause(personId: String, durationMinutes: Int) {
        Haptics.selection()
        let untilMs: Int64 = durationMinutes > 0
            ? Int64(Date().timeIntervalSince1970 * 1000) + Int64(durationMinutes) * 60_000
            : 0
        updateEntityConfig { ec in
            if untilMs > 0 {
                ec.familyLocator.pausedMembers[personId] = untilMs
            } else {
                ec.familyLocator.pausedMembers.removeValue(forKey: personId)
            }
        }
        showToast(untilMs > 0 ? "Location sharing paused" : "Location sharing resumed")
    }

    func executeServiceCalls(_ calls: [ServiceCallSpec], undoLabel: String? = nil) {
        guard !calls.isEmpty else { return }
        Haptics.medium()
        let affected = calls.compactMap { haState.entities[$0.entityId] }
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(affected))
        Task {
            await ha.executeServiceCalls(calls)
        }
        if let undoLabel, !restore.isEmpty {
            offerUndo(label: undoLabel, restoreCalls: restore)
        }
    }

    // MARK: - Household & Living Modes (#2–#10)

    var effectiveUiMode: String {
        UserAccessControl.effectiveUiMode(deviceMode: config.uiMode, policy: activeAccessPolicy)
    }

    var shouldHideExactGps: Bool {
        UserAccessControl.shouldHideExactGps(policy: activeAccessPolicy)
    }

    var batonStatuses: [HouseholdLivingEngine.BatonStatus] {
        HouseholdLivingEngine.evaluateBatons(
            config: config,
            entities: haState.entities,
            timeZone: haState.homeTimeZone,
            haBrainState: useHaBrain ? haState.haBrainState : nil
        )
    }

    var sharedApplianceSlots: [HousingModesEngine.SharedApplianceSlot] {
        HousingModesEngine.evaluateSharedAppliances(
            config: config,
            entities: haState.entities,
            haBrainState: useHaBrain ? haState.haBrainState : nil
        )
    }

    var safetyPlugAlerts: [HousingModesEngine.SafetyPlugAlert] {
        HousingModesEngine.evaluateSafetyPlugs(config: config, entities: haState.entities)
    }

    var petGuardianStatus: HouseholdLivingEngine.PetGuardianStatus? {
        HouseholdLivingEngine.evaluatePetGuardian(config: config, entities: haState.entities, areaOf: haState.areaOf)
    }

    var activeKidRoutines: [HouseholdLivingEngine.KidRoutineStatus] {
        HouseholdLivingEngine.evaluateKidRoutines(
            config.entities.kidRoutines,
            entities: haState.entities,
            rainSoon: false,
            outsideTempC: currentWeatherTempC,
            currentUserId: haState.currentUser?.id,
            timeZone: haState.homeTimeZone
        ).filter { $0.isActiveWindow || $0.doneCount > 0 || forcedKidMode }
    }

    var runningPlugCosts: [HousingModesEngine.RunningPlugCost] {
        let hour = homeCalendar.component(.hour, from: Date())
        return HousingModesEngine.computeRunningPlugCosts(config: config, entities: haState.entities, hourOfDay: hour)
    }

    var subMeterSplits: [HousingModesEngine.SubMeterUsage] {
        let hour = homeCalendar.component(.hour, from: Date())
        return HousingModesEngine.computeSubMeterSplits(config: config, entities: haState.entities, hourOfDay: hour)
    }

    var virtualThermostats: [HousingModesEngine.VirtualThermostatState] {
        HousingModesEngine.evaluateVirtualThermostats(config.entities.renter.virtualThermostats, entities: haState.entities)
    }

    func setDeviceUiMode(_ mode: String) {
        Haptics.selection()
        configStore.update { $0.uiMode = mode }
        config = configStore.current
    }

    func toggleAreaLights(_ summary: AreaSummary) {
        let off = summary.lightsOn > 0
        let ids = off ? summary.lightIds.filter { haState.entities[$0]?.isOn == true } : summary.lightIds
        guard !ids.isEmpty else { return }
        Task {
            try? await ha.callService(domain: "light", service: off ? "turn_off" : "turn_on", entityIds: ids)
        }
    }

    func turnOffEntity(_ entityId: String) {
        let domain = entityId.split(separator: ".").first.map(String.init) ?? "switch"
        Task {
            try? await ha.callService(domain: domain, service: "turn_off", entityId: entityId)
        }
    }

}
