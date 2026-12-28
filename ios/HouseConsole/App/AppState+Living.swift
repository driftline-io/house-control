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
    func toggleBaton(_ status: HouseholdLivingEngine.BatonStatus) {
        if !status.isDone, let warn = HouseholdDFeatures.evaluateDoubleDose(baton: status.baton) {
            _ = warn
            pendingDoubleDoseBaton = status
            return
        }
        commitBatonToggle(status)
    }

    func confirmDoubleDoseBaton(_ status: HouseholdLivingEngine.BatonStatus) {
        pendingDoubleDoseBaton = nil
        commitBatonToggle(status)
    }

    func commitBatonToggle(_ status: HouseholdLivingEngine.BatonStatus) {
        let updated = HouseholdLivingEngine.toggleBaton(
            status.baton,
            currentlyDone: status.isDone,
            actorName: familySenderName
        )
        updateEntityConfigAndSync { ec in
            ec.batons.batons = ec.batons.batons.map { $0.id == updated.id ? updated : $0 }
        }
        if useHaBrain {
            let payload = HouseControlProtocol.ackBatonPayload(
                batonId: updated.id,
                title: updated.title,
                done: !status.isDone,
                actor: familySenderName
            )
            Task { [weak self] in
                _ = await self?.ha.callHaBrain(HouseControlProtocol.cmdAckBaton, payload: payload)
            }
        }
    }

    func saveBatons(_ next: [HouseholdBaton]) {
        updateEntityConfigAndSync { ec in
            ec.batons.batons = next
        }
    }

    func snoozeBatons() {
        let until = Int64(Date().timeIntervalSince1970 * 1000) + 3_600_000
        updateEntityConfigAndSync { ec in
            ec.batons.nudgesSnoozedUntilMs = until
        }
        showToast("Baton nudges snoozed for 1 hour")
    }

    func toggleKidRoutineStep(routineId: String, stepId: String) {
        let todayIso = Self.isoDayFormatter.string(from: Date())
        updateEntityConfigAndSync { ec in
            ec.kidRoutines = ec.kidRoutines.map { r in
                r.id == routineId ? HouseholdLivingEngine.toggleKidStep(r, stepId: stepId, todayIso: todayIso) : r
            }
        }
    }

    func enableStarterKidRoutines() {
        updateEntityConfigAndSync { ec in
            if ec.kidRoutines.isEmpty {
                ec.kidRoutines = [
                    HouseholdLivingEngine.starterKidMorningRoutine(),
                    HouseholdLivingEngine.starterKidBedtimeRoutine(),
                ]
            }
        }
        showToast("Added Morning & Bedtime routines")
    }

    func setPetGuardianEnabled(_ enabled: Bool) {
        updateEntityConfigAndSync { ec in
            ec.petGuardian.enabled = enabled
        }
    }

    // MARK: - Magical Home (#1, #3, #4, #6, #8, #9)

    var isVacationActive: Bool {
        EntityResolver.isVacationActive(config: config, entities: haState.entities)
    }

    var predictedActions: [PredictiveActionEngine.PredictedAction] {
        guard !isVacationActive else { return [] }
        return PredictiveActionEngine.evaluate(
            config: config,
            entities: visibleEntities,
            areas: haState.areas,
            areaOf: haState.areaOf,
            learning: predictiveLearning
        )
    }

    var activeLifeEventModes: [ActiveLifeEventMode] {
        LifeEventModesEngine.activeModes(config: config)
    }

    var stormSurvivalStatus: LifeEventModesEngine.StormSurvivalStatus {
        LifeEventModesEngine.evaluateStormSurvival(config: config, entities: haState.entities)
    }

    var fridgeShoppingTodoEntity: Entity? {
        CompoundConciergeEngine.resolveShoppingTodo(board: config.entities.fridgeBoard, entities: haState.entities)
    }

    func runPredictedAction(_ action: PredictiveActionEngine.PredictedAction) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let hour = homeCalendar.component(.hour, from: Date())
        var entry = predictiveLearning[action.id] ?? PredictiveActionEngine.ActionLearningEntry()
        entry.tapCount += 1
        entry.lastTapMs = nowMs
        entry.lastTapHourMask |= (1 << hour)
        predictiveLearning[action.id] = entry
        persistPredictiveLearning()
        executeServiceCalls(action.calls, undoLabel: action.undoLabel)
    }

    func dismissPredictedAction(_ action: PredictiveActionEngine.PredictedAction) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        var entry = predictiveLearning[action.id] ?? PredictiveActionEngine.ActionLearningEntry()
        entry.dismissCount += 1
        entry.lastDismissMs = nowMs
        predictiveLearning[action.id] = entry
        persistPredictiveLearning()
    }

    func persistPredictiveLearning() {
        if let data = try? JSONEncoder().encode(predictiveLearning),
           let raw = String(data: data, encoding: .utf8) {
            UserDefaults.standard.set(raw, forKey: Self.predictiveLearningKey)
        }
    }

    func activateLifeEventMode(kind: String, areaId: String, durationMinutes: Int) {
        let plan = LifeEventModesEngine.buildActivationPlan(
            kind: kind,
            config: config,
            entities: haState.entities,
            areas: haState.areas,
            areaOf: haState.areaOf,
            areaId: areaId,
            personName: familySenderName,
            durationMinutes: durationMinutes
        )
        updateEntityConfigAndSync { ec in
            let kept = ec.lifeEventModes.activeModes.filter { !($0.kind == kind && (areaId.isBlank || $0.areaId == areaId)) }
            ec.lifeEventModes.activeModes = kept + [plan.mode]
        }
        if !plan.applyCalls.isEmpty {
            executeServiceCalls(plan.applyCalls, undoLabel: plan.summary)
        }
        showToast(plan.summary)
    }

    func endLifeEventMode(_ mode: ActiveLifeEventMode) {
        let restoreCalls = LifeEventModesEngine.buildRestoreCalls(mode: mode)
        updateEntityConfigAndSync { ec in
            ec.lifeEventModes.activeModes.removeAll { $0.id == mode.id }
        }
        if !restoreCalls.isEmpty {
            executeServiceCalls(restoreCalls)
        }
        showToast("Ended \(mode.label.isBlank ? mode.kind.capitalized : mode.label)")
    }

    func handoffAudio(sourceSpeakerId: String, targetSpeakerId: String) {
        guard let src = haState.entities[sourceSpeakerId],
              let dst = haState.entities[targetSpeakerId],
              let plan = ChoreographyEngine.buildAudioHandoff(source: src, target: dst) else { return }
        executeServiceCalls(plan.calls)
        showToast("Moved \(plan.mediaTitle) to \(plan.targetName)")
    }

    func refreshFridgeShoppingItems() {
        guard let tid = fridgeShoppingTodoEntity?.id else {
            fridgeShoppingItems = []
            return
        }
        Task {
            if let items = try? await ha.getTodoItems(entityId: tid) {
                fridgeShoppingItems = items
            }
        }
    }

    func addFridgeShoppingItem(_ text: String) {
        guard let tid = fridgeShoppingTodoEntity?.id else { return }
        fridgeShoppingItems.append(text)
        Task {
            try? await ha.callService(domain: "todo", service: "add_item", entityId: tid, data: ["item": .string(text)])
            try? await Task.sleep(nanoseconds: 500_000_000)
            refreshFridgeShoppingItems()
        }
    }

    func completeFridgeShoppingItem(_ item: String) {
        guard let tid = fridgeShoppingTodoEntity?.id else { return }
        fridgeShoppingItems.removeAll { $0 == item }
        Task {
            try? await ha.callService(domain: "todo", service: "update_item", entityId: tid, data: ["item": .string(item), "status": .string("completed")])
            try? await Task.sleep(nanoseconds: 500_000_000)
            refreshFridgeShoppingItems()
        }
    }

    func addFridgeSketch(_ note: FridgeSketchNote) {
        updateEntityConfigAndSync { ec in
            ec.fridgeBoard.sketches = Array(([note] + ec.fridgeBoard.sketches).prefix(8))
        }
    }

    func deleteFridgeSketch(_ id: String) {
        updateEntityConfigAndSync { ec in
            ec.fridgeBoard.sketches.removeAll { $0.id == id }
        }
    }

    func saveFridgeMeal(_ entry: MealPlanEntry) {
        updateEntityConfigAndSync { ec in
            ec.fridgeBoard.meals.removeAll { $0.dayOfWeek == entry.dayOfWeek }
            if !entry.title.isBlank {
                ec.fridgeBoard.meals.append(entry)
                ec.fridgeBoard.meals.sort { $0.dayOfWeek < $1.dayOfWeek }
            }
        }
    }

    func setChoreographyFlags(movieDim: Bool? = nil, doorbellPip: Bool? = nil, whisperNight: Bool? = nil) {
        updateEntityConfigAndSync { ec in
            if let m = movieDim { ec.choreography.movieDimEnabled = m }
            if let d = doorbellPip { ec.choreography.tvDoorbellPipEnabled = d }
            if let w = whisperNight { ec.whisperNightMode = w }
        }
    }

    func executeCompoundPlan(_ plan: CompoundConciergeEngine.CompoundPlan) {
        guard !plan.steps.isEmpty else { return }
        var directCalls: [ServiceCallSpec] = []
        var newPromises: [HousePromise] = []
        var newTimers: [SharedTimer] = []
        var addedTodo = false
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        for step in plan.steps {
            switch step.kind {
            case let .climateOverride(entityId, overrideKind, durationMinutes):
                if let ent = haState.entities[entityId] {
                    startClimateOverride(ent, kind: overrideKind, durationMinutes: durationMinutes)
                }
            case let .timedPromise(promise):
                newPromises.append(promise)
            case let .shoppingAdd(todoEntityId, itemText):
                addedTodo = true
                directCalls.append(ServiceCallSpec(domain: "todo", service: "add_item", entityId: todoEntityId, data: ["item": .string(itemText)]))
            case let .timer(label, durationSec):
                newTimers.append(SharedTimer(
                    id: "tm_\(nowMs)_\(newTimers.count)",
                    label: label,
                    durationSec: durationSec,
                    endEpochMs: nowMs + Int64(durationSec) * 1000,
                    createdBy: familySenderName
                ))
            case let .moodPaint(_, _, calls):
                directCalls.append(contentsOf: calls)
            case let .directService(calls):
                directCalls.append(contentsOf: calls)
            }
        }
        if !newPromises.isEmpty || !newTimers.isEmpty {
            updateEntityConfigAndSync { ec in
                ec.promises.append(contentsOf: newPromises)
                ec.sharedTimers.append(contentsOf: newTimers)
            }
        }
        if !directCalls.isEmpty {
            executeServiceCalls(directCalls, undoLabel: "Concierge (\(plan.steps.count) actions)")
            if addedTodo {
                Task {
                    try? await Task.sleep(nanoseconds: 700_000_000)
                    refreshFridgeShoppingItems()
                }
            }
        }
        showToast("Ran \(plan.steps.count) action\(plan.steps.count == 1 ? "" : "s")")
    }

    func togglePetManualArm() {
        updateEntityConfigAndSync { ec in
            ec.petGuardian.manualArmed.toggle()
        }
    }

    func setSharedApplianceQueueEnabled(_ enabled: Bool) {
        updateEntityConfigAndSync { ec in
            ec.sharedLiving.enabled = enabled
        }
    }

    func claimSharedAppliance(entityId: String, name: String, asNext: Bool) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let me = familySenderName
        updateEntityConfigAndSync { ec in
            let existing = ec.sharedLiving.applianceClaims.first(where: { $0.entityId == entityId })
            let nextClaim: ApplianceClaim
            if asNext {
                var c = existing ?? ApplianceClaim(entityId: entityId, applianceName: name)
                c.nextInQueue = me
                nextClaim = c
            } else {
                nextClaim = ApplianceClaim(
                    entityId: entityId,
                    applianceName: name,
                    claimedBy: me,
                    claimedAtMs: nowMs,
                    nextInQueue: (existing?.nextInQueue == me ? "" : existing?.nextInQueue) ?? ""
                )
            }
            ec.sharedLiving.applianceClaims.removeAll { $0.entityId == entityId }
            ec.sharedLiving.applianceClaims.append(nextClaim)
        }
        if useHaBrain && !asNext {
            let payload = HouseControlProtocol.claimAppliancePayload(
                entityId: entityId,
                applianceName: name,
                actor: me
            )
            Task { [weak self] in
                _ = await self?.ha.callHaBrain(HouseControlProtocol.cmdClaimAppliance, payload: payload)
            }
        }
    }

    func nudgeSharedAppliance(_ slot: HousingModesEngine.SharedApplianceSlot) {
        let who = slot.claimedBy.isEmpty ? "everyone" : slot.claimedBy
        let msg = "Friendly nudge for \(who): \(slot.name) (\(slot.stateLabel)) is ready to unload!"
        Task {
            _ = try? await sendFamilyMessage(to: FamilyMessaging.familyGroupId, recipientName: "Family Chat", text: msg)
            showToast("Sent friendly nudge to Family Chat")
        }
    }

    func toggleVirtualThermostat(_ id: String) {
        updateEntityConfigAndSync { ec in
            for idx in ec.renter.virtualThermostats.indices where ec.renter.virtualThermostats[idx].id == id {
                ec.renter.virtualThermostats[idx].enabled.toggle()
            }
        }
    }

    func setVirtualThermostatTarget(_ id: String, targetC: Double) {
        updateEntityConfigAndSync { ec in
            for idx in ec.renter.virtualThermostats.indices where ec.renter.virtualThermostats[idx].id == id {
                ec.renter.virtualThermostats[idx].targetTempC = targetC
            }
        }
    }

    func saveGuestStay(_ next: GuestStayConfig) {
        updateEntityConfigAndSync { ec in
            ec.guestStay = next
        }
    }

    func callFamilyAlert() {
        let msg = "\(familySenderName) pressed Call Family — please check in."
        Task {
            _ = try? await sendFamilyMessage(to: FamilyMessaging.familyGroupId, recipientName: "Family Chat", text: msg)
            showToast("Family alert sent to everyone")
        }
    }

    func addHomeProfile(_ profile: HomeProfile, token: String) async {
        await auth.saveHomeToken(homeId: profile.id, token: token)
        configStore.update { cur in
            cur.savedHomes.removeAll { $0.id == profile.id }
            cur.savedHomes.append(profile)
        }
        config = configStore.current
        if profile.role == "care" {
            await refreshCareHomeGlances()
        }
    }

    func switchHomeProfile(_ profile: HomeProfile) async {
        let prevId = config.activeHomeId.isBlank ? "primary" : config.activeHomeId
        let ok = await auth.activateHomeProfileToken(previousHomeId: prevId, targetHomeId: profile.id)
        guard ok || profile.id == prevId else {
            showToast("No access token stored for \(profile.name)")
            return
        }
        configStore.update { cur in
            if !cur.savedHomes.contains(where: { $0.id == prevId }) {
                cur.savedHomes.append(
                    HomeProfile(
                        id: prevId,
                        name: cur.homeName.isBlank ? "Primary Home" : cur.homeName,
                        role: "primary",
                        haLocalUrl: cur.haLocalUrl,
                        haRemoteUrl: cur.haRemoteUrl
                    )
                )
            }
            cur.activeHomeId = profile.id
            cur.homeName = profile.name
            cur.haLocalUrl = profile.haLocalUrl
            cur.haRemoteUrl = profile.haRemoteUrl
        }
        config = configStore.current
        await endpoints.reset()
        await ha.reconnect()
        showToast("Switched to \(profile.name)")
    }

    func deleteHomeProfile(_ id: String) async {
        await auth.deleteHomeToken(homeId: id)
        configStore.update { cur in
            cur.savedHomes.removeAll { $0.id == id }
        }
        config = configStore.current
        careHomeGlances.removeAll { $0.profileId == id }
    }

    func refreshCareHomeGlances() async {
        let careHomes = config.savedHomes.filter { $0.role == "care" }
        guard !careHomes.isEmpty else {
            careHomeGlances = []
            return
        }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        var out: [HousingModesEngine.CareHomeGlance] = []
        for prof in careHomes {
            let res = await auth.fetchCareHomeStates(profile: prof)
            switch res {
            case .success(let states):
                out.append(HousingModesEngine.evaluateCareHomeSnapshot(profile: prof, states: states, nowMs: nowMs, timeZone: haState.homeTimeZone))
            case .failure:
                out.append(
                    HousingModesEngine.CareHomeGlance(
                        profileId: prof.id,
                        homeName: prof.name,
                        level: .offline,
                        headline: "Unable to reach right now",
                        detail: "Check network or access token",
                        checkedAtMs: nowMs
                    )
                )
            }
        }
        careHomeGlances = out
    }

    func startCareHomePollLoop() {
        careHomePollTask?.cancel()
        careHomePollTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { break }
                if self.config.savedHomes.contains(where: { $0.role == "care" }) {
                    await self.refreshCareHomeGlances()
                }
                try? await Task.sleep(nanoseconds: 300_000_000_000)
            }
        }
    }

    // MARK: - Quick House Routines

    func runGoodnight() {
        Haptics.medium()
        let onLights = allIndividualLights.filter(\.isOn)
        let openCovers = houseCovers.filter { $0.state == "open" || $0.state == "opening" }
        let affected = onLights + openCovers
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(affected))

        Task {
            if !onLights.isEmpty {
                try? await ha.callService(domain: "light", service: "turn_off", entityIds: onLights.map(\.id))
            }
            if !openCovers.isEmpty {
                try? await ha.callService(domain: "cover", service: "close_cover", entityIds: openCovers.map(\.id))
            }
            if let lock = EntityResolver.primaryLock(config: config, entities: haState.entities),
               lock.state != "locked" {
                try? await ha.callService(domain: "lock", service: "lock", entityId: lock.id)
            }
        }
        if !restore.isEmpty {
            offerUndo(label: "Goodnight routine", restoreCalls: restore)
        } else {
            showToast("Goodnight routine sent")
        }
    }

    func runLeaveHome() {
        Haptics.medium()
        let onLights = allIndividualLights.filter(\.isOn)
        let activeClimates = houseClimates.filter { $0.available && $0.state != "off" }
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(onLights + activeClimates))

        Task {
            if !onLights.isEmpty {
                try? await ha.callService(domain: "light", service: "turn_off", entityIds: onLights.map(\.id))
            }
            if !activeClimates.isEmpty {
                try? await ha.callService(
                    domain: "climate",
                    service: "set_hvac_mode",
                    entityIds: activeClimates.map(\.id),
                    data: ["hvac_mode": .string("off")]
                )
            }
            if let lock = EntityResolver.primaryLock(config: config, entities: haState.entities),
               lock.state != "locked" {
                try? await ha.callService(domain: "lock", service: "lock", entityId: lock.id)
            }
        }
        if !restore.isEmpty {
            offerUndo(label: "Leave home routine", restoreCalls: restore)
        } else {
            showToast("Leave home routine sent")
        }
    }

    // MARK: - Favorites & Saved Moods

    func togglePinnedFavorite(_ entityId: String) {
        Haptics.selection()
        configStore.update { cfg in
            if let idx = cfg.entities.pinnedFavorites.firstIndex(of: entityId) {
                cfg.entities.pinnedFavorites.remove(at: idx)
            } else {
                cfg.entities.pinnedFavorites.append(entityId)
            }
        }
    }

    func captureMood(name: String, areaId: String? = nil) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        let candidates: [Entity]
        if let areaId {
            candidates = visibleEntities.values.filter {
                haState.areaOf[$0.id] == areaId && SceneSnapshotter.moodDomains.contains($0.domain)
            }
        } else {
            candidates = visibleEntities.values.filter {
                SceneSnapshotter.moodDomains.contains($0.domain) && ($0.isOn || $0.domain == "cover")
            }
        }
        let captured = SceneSnapshotter.captureAll(candidates)
        guard !captured.isEmpty else {
            showToast("No controllable entities found to capture")
            return
        }
        let scene = SavedScene(
            id: SceneSnapshotter.makeSceneId(name: trimmed),
            name: trimmed,
            icon: areaId == nil ? "sparkles" : "lamp.floor.fill",
            states: captured,
            createdAt: Int64(Date().timeIntervalSince1970 * 1000)
        )
        configStore.update { cfg in
            cfg.entities.savedScenes.append(scene)
        }
        Haptics.success()
        showToast("Saved mood \"\(trimmed)\" (\(captured.count) entities)")
    }

    func applySavedScene(_ scene: SavedScene) {
        let targetEntities = scene.states.compactMap { haState.entities[$0.entityId] }
        let restore = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(targetEntities))
        let applyCalls = SceneSnapshotter.buildRestoreCalls(scene.states)
        Haptics.medium()
        Task {
            await ha.executeServiceCalls(applyCalls)
        }
        offerUndo(label: "Mood \"\(scene.name)\"", restoreCalls: restore)
    }

    func deleteSavedScene(_ id: String) {
        configStore.update { cfg in
            cfg.entities.savedScenes.removeAll { $0.id == id }
        }
    }

}
