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
    // MARK: - Intercom, Shared Timers, Local Alarms & Ambient Idle

    func showIncomingIntercomBanner(_ ev: IntercomEvent) {
        incomingBannerTask?.cancel()
        activeIncomingIntercom = ev
        incomingBannerTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 10_000_000_000)
            guard !Task.isCancelled else { return }
            if self?.activeIncomingIntercom?.id == ev.id {
                self?.activeIncomingIntercom = nil
            }
        }
    }

    func dismissIncomingIntercom() {
        incomingBannerTask?.cancel()
        activeIncomingIntercom = nil
    }

    func sendTextIntercom(
        targetId: String,
        speakerIds: [String] = [],
        personIds: [String] = [],
        includeDevices: Bool = false,
        volumeLevel: Double? = nil,
        duckAndResume: Bool = true,
        message: String
    ) async {
        let speakers = EntityResolver.intercomSpeakers(
            config: config,
            entities: visibleEntities,
            platformOf: haState.platformOf,
            deviceOf: haState.deviceOf,
            areaOf: haState.areaOf
        )
        let ttsEntity = EntityResolver.primaryTtsEntity(entities: haState.entities)?.id
        let targetSpeakerIds: [String]
        if !speakerIds.isEmpty {
            targetSpeakerIds = speakerIds
        } else if targetId == "all" {
            targetSpeakerIds = speakers.map(\.id)
        } else if targetId == "devices" || targetId == "family" || !personIds.isEmpty {
            targetSpeakerIds = []
        } else {
            targetSpeakerIds = [targetId]
        }

        let targetLabel: String = {
            if !speakerIds.isEmpty || !personIds.isEmpty {
                var parts: [String] = []
                if speakerIds.count == 1 { parts.append(haState.entities[speakerIds[0]]?.name ?? speakerIds[0]) }
                else if speakerIds.count > 1 { parts.append("\(speakerIds.count) speakers") }
                if includeDevices { parts.append("Consoles") }
                if personIds.count == 1 {
                    parts.append(personIds[0] == FamilyMessaging.familyGroupId ? "Family Chat" : (haState.entities[personIds[0]]?.name ?? "Family"))
                } else if personIds.count > 1 {
                    parts.append("\(personIds.count) people")
                }
                return parts.joined(separator: " + ")
            }
            if targetId == "all" { return "All" }
            if targetId == "devices" { return "Consoles" }
            if targetId == "family" { return "Family Chat" }
            return haState.entities[targetId]?.name ?? targetId
        }()

        if !targetSpeakerIds.isEmpty {
            try? await ha.speakTts(
                speakerIds: targetSpeakerIds,
                message: message,
                ttsEntityId: ttsEntity,
                broadcastVolume: volumeLevel,
                duckAndResume: duckAndResume
            )
        }
        let destPeople = personIds.isEmpty && targetId == "family" ? [FamilyMessaging.familyGroupId] : personIds
        for pid in destPeople {
            let pName = pid == FamilyMessaging.familyGroupId ? "Family Chat" : (haState.entities[pid]?.name ?? pid)
            _ = try? await sendFamilyMessage(to: pid, recipientName: pName, text: message)
        }
        if includeDevices || targetId == "all" || targetId == "devices" || (targetSpeakerIds.isEmpty && destPeople.isEmpty) {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            let payload: JSONObject = [
                "id": .string("ic_\(nowMs)"),
                "sender": .string(haState.currentUser?.name ?? intercomAudio.senderName),
                "sender_id": .string(intercomAudio.deviceId),
                "target": .string(targetId == "all" ? "all" : "devices"),
                "message": .string(message),
                "ts": .int(nowMs),
            ]
            try? await ha.fireEvent(eventType: AppConfig.haIntercomEventType, data: payload)
        }
        Haptics.success()
        showToast("Sent announcement to \(targetLabel)")
    }

    func sendVoiceIntercom(
        targetId: String,
        speakerIds: [String] = [],
        personIds: [String] = [],
        includeDevices: Bool = false,
        playChime: Bool = true,
        volumeLevel: Double? = nil,
        duckAndResume: Bool = true,
        clip: RecordedVoiceClip
    ) async {
        let speakers = EntityResolver.intercomSpeakers(
            config: config,
            entities: visibleEntities,
            platformOf: haState.platformOf,
            deviceOf: haState.deviceOf,
            areaOf: haState.areaOf
        )
        let targetSpeakerIds: [String]
        if !speakerIds.isEmpty {
            targetSpeakerIds = speakerIds
        } else if targetId == "all" {
            targetSpeakerIds = speakers.map(\.id)
        } else if targetId == "devices" || targetId == "family" || !personIds.isEmpty {
            targetSpeakerIds = []
        } else {
            targetSpeakerIds = [targetId]
        }
        let destPeople = personIds.isEmpty && targetId == "family" ? [FamilyMessaging.familyGroupId] : personIds
        let needsConsoleEvent = includeDevices || targetId == "all" || targetId == "devices" || (targetSpeakerIds.isEmpty && destPeople.isEmpty)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        var parts: [String] = []
        if !targetSpeakerIds.isEmpty || needsConsoleEvent {
            let prepared: (data: Data, mimeType: String, ext: String) = (!targetSpeakerIds.isEmpty && playChime)
                ? IntercomAudioEngine.prependChimeToM4aAsWav(clip.data)
                : (clip.data, clip.mimeType, clip.fileExtension)
            let fileName = "intercom_\(nowMs).\(prepared.ext)"
            guard let mediaContentId = try? await ha.uploadLocalMedia(fileName: fileName, bytes: prepared.data, mimeType: prepared.mimeType) else {
                Haptics.warning()
                showToast("Could not upload voice note to Home Assistant")
                return
            }
            if !targetSpeakerIds.isEmpty {
                if let report = try? await ha.broadcastMediaToSpeakers(
                    speakerIds: targetSpeakerIds,
                    mediaContentId: mediaContentId,
                    mimeType: prepared.mimeType,
                    durationMs: clip.durationMs + (playChime ? 500 : 0),
                    broadcastVolume: volumeLevel,
                    duckAndResume: duckAndResume
                ) {
                    parts.append(report.totalCount == 1 ? (haState.entities[report.succeededIds[0]]?.name ?? "Speaker") : "\(report.succeededIds.count)/\(report.totalCount) speakers")
                }
            }
            if needsConsoleEvent {
                let payload: JSONObject = [
                    "id": .string("ic_\(nowMs)"),
                    "sender": .string(haState.currentUser?.name ?? intercomAudio.senderName),
                    "sender_id": .string(intercomAudio.deviceId),
                    "target": .string(targetId == "all" ? "all" : "devices"),
                    "message": .string(FamilyMessaging.voiceNoteSummaryText(durationSec: clip.durationSec)),
                    "media_content_id": .string(mediaContentId),
                    "ts": .int(nowMs),
                ]
                try? await ha.fireEvent(eventType: AppConfig.haIntercomEventType, data: payload)
                if targetSpeakerIds.isEmpty { parts.append("Consoles") }
            }
        }

        if !destPeople.isEmpty {
            var sharedId: String? = haState.isAdmin
                ? (try? await ha.uploadLocalMedia(fileName: "fmsg_\(nowMs).m4a", bytes: clip.data, mimeType: "audio/mp4"))
                : nil
            for pid in destPeople {
                let pName = pid == FamilyMessaging.familyGroupId ? "Family Chat" : (haState.entities[pid]?.name ?? pid)
                if let sent = try? await ha.sendFamilyVoiceMessage(
                    senderPersonId: familySenderId,
                    senderName: familySenderName,
                    senderDeviceId: intercomAudio.deviceId,
                    recipientPersonId: pid,
                    recipientName: pName,
                    audioBytes: clip.data,
                    durationSec: clip.durationSec,
                    waveform: clip.waveform,
                    preUploadedMediaId: sharedId
                ), sharedId == nil, !sent.audioMediaId.isEmpty {
                    sharedId = sent.audioMediaId
                }
            }
            parts.append(destPeople.count == 1 ? (destPeople[0] == FamilyMessaging.familyGroupId ? "Family Chat" : (haState.entities[destPeople[0]]?.name ?? "Family")) : "\(destPeople.count) people")
        }

        Haptics.success()
        showToast("Voice sent to \(parts.isEmpty ? targetId : parts.joined(separator: " + "))")
    }

    func addSharedTimer(label: String, durationSec: Int) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let timer = SharedTimer(
            id: "timer_\(nowMs)",
            label: label,
            durationSec: durationSec,
            endEpochMs: nowMs + Int64(durationSec) * 1000,
            pausedRemainingSec: 0,
            createdBy: haState.currentUser?.name ?? intercomAudio.senderName,
            dismissed: false
        )
        configStore.update { cfg in
            cfg.entities.sharedTimers.append(timer)
        }
        Haptics.success()
        showToast("Started \(label)")
    }

    func togglePauseSharedTimer(_ id: String, nowMs: Int64) {
        Haptics.selection()
        configStore.update { cfg in
            guard let idx = cfg.entities.sharedTimers.firstIndex(where: { $0.id == id }) else { return }
            var timer = cfg.entities.sharedTimers[idx]
            if timer.isPaused {
                timer.endEpochMs = nowMs + Int64(timer.pausedRemainingSec) * 1000
                timer.pausedRemainingSec = 0
            } else {
                timer.pausedRemainingSec = timer.remainingSec(nowMs: nowMs)
                timer.endEpochMs = 0
            }
            cfg.entities.sharedTimers[idx] = timer
        }
    }

    func deleteSharedTimer(_ id: String) {
        Haptics.light()
        configStore.update { cfg in
            cfg.entities.sharedTimers.removeAll { $0.id == id }
        }
    }

    func addLocalAlarm(_ alarm: LocalAlarm) {
        localAlarms.append(alarm)
        scheduleNotification(for: alarm)
        Haptics.success()
        showToast("Saved alarm for \(String(format: "%02d:%02d", alarm.hour, alarm.minute))")
    }

    func setLocalAlarmEnabled(_ id: String, enabled: Bool) {
        guard let idx = localAlarms.firstIndex(where: { $0.id == id }) else { return }
        localAlarms[idx].enabled = enabled
        localAlarms[idx].snoozedUntilMs = 0
        if enabled {
            scheduleNotification(for: localAlarms[idx])
        } else {
            UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: [id])
        }
    }

    func deleteLocalAlarm(_ id: String) {
        localAlarms.removeAll { $0.id == id }
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: [id])
    }

    func snoozeLocalAlarm(_ id: String, minutes: Int) {
        guard let idx = localAlarms.firstIndex(where: { $0.id == id }) else { return }
        localAlarms[idx].snoozedUntilMs = Int64(Date().addingTimeInterval(Double(minutes) * 60.0).timeIntervalSince1970 * 1000)
    }

    func dismissLocalAlarm(_ id: String, at date: Date) {
        guard let idx = localAlarms.firstIndex(where: { $0.id == id }) else { return }
        localAlarms[idx].lastFiredKey = AlarmEvaluator.fireKey(for: date)
        localAlarms[idx].snoozedUntilMs = 0
        if localAlarms[idx].weekdays.isEmpty {
            localAlarms[idx].enabled = false
        }
    }

    func persistLocalAlarms() {
        if let data = try? JSONEncoder().encode(localAlarms),
           let str = String(data: data, encoding: .utf8) {
            defaults.set(str, forKey: Self.localAlarmsKey)
        }
    }

    func scheduleNotification(for alarm: LocalAlarm) {
        let alarmCopy = alarm
        Task {
            let center = UNUserNotificationCenter.current()
            let granted = (try? await center.requestAuthorization(options: [.alert, .sound])) ?? false
            guard granted else { return }
            let idsToClear = [alarmCopy.id] + (1...7).map { "\(alarmCopy.id)_w\($0)" }
            center.removePendingNotificationRequests(withIdentifiers: idsToClear)
            let content = UNMutableNotificationContent()
            content.title = alarmCopy.label.isEmpty ? "House Control Alarm" : alarmCopy.label
            content.body = String(format: "%02d:%02d", alarmCopy.hour, alarmCopy.minute)
            content.sound = .default
            if alarmCopy.weekdays.isEmpty {
                var comps = DateComponents()
                comps.hour = alarmCopy.hour
                comps.minute = alarmCopy.minute
                let trigger = UNCalendarNotificationTrigger(dateMatching: comps, repeats: false)
                try? await center.add(UNNotificationRequest(identifier: alarmCopy.id, content: content, trigger: trigger))
            } else {
                for wd in Set(alarmCopy.weekdays) where (1...7).contains(wd) {
                    var comps = DateComponents()
                    comps.hour = alarmCopy.hour
                    comps.minute = alarmCopy.minute
                    comps.weekday = wd
                    let trigger = UNCalendarNotificationTrigger(dateMatching: comps, repeats: true)
                    try? await center.add(UNNotificationRequest(identifier: "\(alarmCopy.id)_w\(wd)", content: content, trigger: trigger))
                }
            }
        }
    }

    func resetAmbientIdleTimer() {
        idleAmbientTask?.cancel()
        guard ambientIdleMinutes > 0, signedIn, config.setupComplete else { return }
        let mins = UInt64(ambientIdleMinutes)
        idleAmbientTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: mins * 60_000_000_000)
            guard !Task.isCancelled, let self else { return }
            if !self.showAmbientMode && !self.showSettings && !self.showSetupWizard {
                self.showAmbientMode = true
            }
        }
    }

    // MARK: - WidgetKit & Siri Pending Route Sync

    func syncWidgetSnapshot(forceReload: Bool) {
        let now = Date()
        if !forceReload && now.timeIntervalSince(lastWidgetSyncAt) < 20.0 {
            return
        }
        lastWidgetSyncAt = now
        let widgetSnap = WidgetSnapshotBuilder.build(
            config: config,
            entities: visibleEntities,
            areas: Dictionary(uniqueKeysWithValues: visibleAreas.map { ($0.id, $0) }),
            areaOf: haState.areaOf,
            hiddenIds: haState.hiddenIds,
            isOnline: haState.link == .online,
            isRestricted: isRestrictedSession,
            haUnitSystem: haState.homeUnitSystem
        )
        widgetSnapshotStore.save(widgetSnap)
        if watchBridge.needsSnapshotPush {
            let cfgSnapshot = config
            let homeLabel = homeName
            let canSyncWatchCreds = !isRestrictedSession && (haState.isAdmin || haState.policyReady)
            Task { [weak self] in
                guard let self else { return }
                let creds = canSyncWatchCreds
                    ? await self.auth.exportForWatchSync(config: cfgSnapshot, homeName: homeLabel)
                    : nil
                self.watchBridge.pushSnapshotIfNeeded(widgetSnap, credentials: creds)
            }
        }
        if forceReload || now.timeIntervalSince(lastWidgetReloadAt) >= 20.0 {
            lastWidgetReloadAt = now
            WidgetCenter.shared.reloadAllTimelines()
        }
        syncLiveActivityIfNeeded(snapshot: widgetSnap)
    }

    func syncLiveActivityIfNeeded(snapshot: WidgetSnapshot) {
        #if canImport(ActivityKit)
        guard #available(iOS 16.2, *) else { return }
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        if isRestrictedSession {
            for act in Activity<HouseActivityAttributes>.activities {
                Task { await act.end(nil, dismissalPolicy: .immediate) }
            }
            return
        }

        let desired: (kind: String, title: String, route: String, state: HouseActivityAttributes.ContentState)? = {
            if let evName = snapshot.evName, snapshot.evState == "Charging" {
                let pct = snapshot.evBatteryPct.map { Int($0.rounded()) }
                let rangeText = snapshot.evRangeKm.map {
                    "\(HouseUnits.formatDistanceKm($0, imperial: unitPrefs.isImperialDistance)) range"
                } ?? "Charging at home"
                return (
                    kind: "ev_charging",
                    title: evName,
                    route: "energy",
                    state: HouseActivityAttributes.ContentState(
                        statusLine: pct.map { "Charging · \($0)%" } ?? "EV Charging",
                        subtitle: rangeText,
                        progress: snapshot.evBatteryPct.map { min(max($0 / 100.0, 0), 1) },
                        badge: pct.map { "\($0)%" } ?? "EV"
                    )
                )
            }
            if let cycle = activeApplianceCycles.first {
                return (
                    kind: "appliance",
                    title: cycle.name,
                    route: "devices",
                    state: HouseActivityAttributes.ContentState(
                        statusLine: cycle.status,
                        subtitle: homeName,
                        progress: nil,
                        badge: "ACTIVE"
                    )
                )
            }
            if let ov = activeClimateOverrides.first {
                let remMin = max(1, Int((ov.untilMs - Int64(Date().timeIntervalSince1970 * 1000)) / 60_000))
                return (
                    kind: "climate_override",
                    title: ov.zoneName,
                    route: "climate",
                    state: HouseActivityAttributes.ContentState(
                        statusLine: ov.label.isBlank ? ov.kind.capitalized : ov.label,
                        subtitle: "\(remMin)m remaining",
                        progress: nil,
                        badge: "\(remMin)m"
                    )
                )
            }
            return nil
        }()

        let existing = Activity<HouseActivityAttributes>.activities
        guard let target = desired else {
            for act in existing {
                Task { await act.end(nil, dismissalPolicy: .default) }
            }
            return
        }
        if let current = existing.first(where: { $0.attributes.kind == target.kind && $0.attributes.title == target.title }) {
            Task {
                await current.update(ActivityContent(state: target.state, staleDate: Date().addingTimeInterval(600)))
            }
        } else {
            for act in existing {
                Task { await act.end(nil, dismissalPolicy: .immediate) }
            }
            let attrs = HouseActivityAttributes(kind: target.kind, title: target.title, deepLinkRoute: target.route)
            _ = try? Activity.request(
                attributes: attrs,
                content: ActivityContent(state: target.state, staleDate: Date().addingTimeInterval(600)),
                pushType: nil
            )
        }
        #endif
    }

    func handleGeofenceLocation(_ location: CLLocation) {
        guard location.horizontalAccuracy >= 0 && location.horizontalAccuracy <= 220 else { return }
        guard let homeZone = haState.entities["zone.home"],
              let homeLat = homeZone.double("latitude"),
              let homeLon = homeZone.double("longitude") else { return }
        let radius = min(max(homeZone.double("radius") ?? 100.0, 30.0), 2_000.0)
        let homeLoc = CLLocation(latitude: homeLat, longitude: homeLon)
        let dist = location.distance(from: homeLoc)
        let exitThreshold = radius + max(35.0, radius * 0.25)
        let enterThreshold = max(25.0, radius - 10.0)

        guard let wasInside = geofenceInsideHome else {
            geofenceInsideHome = (dist <= radius)
            return
        }

        let now = Date()
        if wasInside && dist > exitThreshold {
            geofenceInsideHome = false
            guard now.timeIntervalSince(lastGeofenceExitNotifyAt) >= 900 else { return }
            let report = HouseholdLivingEngine.evaluatePreFlightCheck(config: config, entities: visibleEntities)
            if !report.allClear {
                lastGeofenceExitNotifyAt = now
                postLocalGeofenceAlert(
                    id: "geofence_preflight",
                    title: "Leaving Home · Pre-Flight Check",
                    body: "\(report.headline): \(report.items.map(\.title).joined(separator: " · "))"
                )
            }
        } else if !wasInside && dist <= enterThreshold {
            geofenceInsideHome = true
            guard now.timeIntervalSince(lastGeofenceEnterNotifyAt) >= 900 else { return }
            guard !isRestrictedSession, haState.isAdmin, config.entities.departureArrival.autoLatePathway else { return }
            let homeCount = EntityResolver.people(entities: visibleEntities).filter {
                $0.state.caseInsensitiveCompare("home") == .orderedSame
            }.count
            let hour = homeCalendar.component(.hour, from: now)
            let arrival = HouseholdLivingEngine.buildArrivalChoreography(
                config: config,
                entities: visibleEntities,
                isFirstHome: homeCount == 0,
                hourOfDay: hour
            )
            if !arrival.calls.isEmpty {
                lastGeofenceEnterNotifyAt = now
                Task { @MainActor [weak self] in
                    await self?.ha.executeServiceCalls(arrival.calls)
                }
                postLocalGeofenceAlert(
                    id: "geofence_arrival",
                    title: "Welcome Home",
                    body: arrival.label
                )
            }
        }
    }

    func postLocalGeofenceAlert(id: String, title: String, body: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        let req = UNNotificationRequest(identifier: id, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(req)
    }

    func syncToAppleWatch(force: Bool = true) async {
        guard signedIn, config.hasHaUrl else { return }
        let blocked = isRestrictedSession || forcedKidMode || (!haState.isAdmin && !haState.policyReady)
        if blocked {
            watchBridge.clearWatchCredentials()
            return
        }
        guard let payload = await auth.exportForWatchSync(config: config, homeName: homeName) else { return }
        let snap = widgetSnapshotStore.load()
        watchBridge.pushCredentials(payload, snapshot: snap, force: force)
    }

    func consumePendingIntentRoute() {
        let shared = HouseSharedGroup.sharedDefaults()
        guard let dest = shared.string(forKey: "house_console.pending_route")?.lowercased() else { return }
        shared.removeObject(forKey: "house_console.pending_route")
        switch dest {
        case "house", "3d":
            if canUse3D { open3DHouse = true }
        case "search":
            showQuickSearch = true
        case "assistant":
            if !isRestrictedSession { showAssistant = true }
        case "intercom":
            showIntercom = true
        default:
            navigateToSpaceKey(dest)
        }
    }
}

final class HomeGeofenceCoordinator: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private let onLocation: @MainActor (CLLocation) -> Void

    init(onLocation: @escaping @MainActor (CLLocation) -> Void) {
        self.onLocation = onLocation
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = 40
        let status = manager.authorizationStatus
        if status == .authorizedAlways || status == .authorizedWhenInUse {
            manager.startMonitoringSignificantLocationChanges()
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        if status == .authorizedAlways || status == .authorizedWhenInUse {
            manager.startMonitoringSignificantLocationChanges()
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let latest = locations.last else { return }
        let callback = onLocation
        Task { @MainActor in
            callback(latest)
        }
    }
}
