import Foundation
import Observation
import WatchConnectivity
import HouseCore

/// iPhone-side `WatchConnectivity` bridge that automatically pushes Home Assistant credentials
/// and live glance snapshots to the paired Apple Watch (`HouseWatch`) over Apple's encrypted channel.
@MainActor
@Observable
final class WatchConnectivityBridge: NSObject {
    static let credentialsKey = "house_watch.credentials.v1"
    static let snapshotKey = "house_watch.snapshot.v1"
    static let doorbellKey = "house_watch.doorbell.v1"
    static let requestSyncKey = "house_watch.request_sync"

    var isSupported: Bool = WCSession.isSupported()
    var isPaired: Bool = false
    var isWatchAppInstalled: Bool = false
    var isReachable: Bool = false
    var lastSyncedAt: Date?
    var lastStatus: String?

    private var onSyncRequested: (@MainActor () async -> Void)?
    private var lastSnapshotPushAt: Date = .distantPast
    private var lastCredentialsPayloadData: Data?

    func start(onSyncRequested: @escaping @MainActor () async -> Void) {
        self.onSyncRequested = onSyncRequested
        guard WCSession.isSupported() else {
            isSupported = false
            return
        }
        let session = WCSession.default
        session.delegate = self
        session.activate()
        refreshSessionState(session)
    }

    func pushCredentials(_ payload: WatchCredentialPayload, snapshot: WidgetSnapshot? = nil, force: Bool = false) {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        guard session.activationState == .activated else { return }
        guard let credData = try? JSONEncoder().encode(payload) else { return }
        if !force, credData == lastCredentialsPayloadData, snapshot == nil { return }

        var context: [String: Any] = [Self.credentialsKey: credData]
        if let snapshot, let snapData = try? JSONEncoder().encode(snapshot) {
            context[Self.snapshotKey] = snapData
        }

        do {
            try session.updateApplicationContext(context)
            lastCredentialsPayloadData = credData
            lastSyncedAt = Date()
            if session.isReachable {
                session.sendMessage(context, replyHandler: nil, errorHandler: nil)
                lastStatus = payload.signedOut ? "Signed out on Apple Watch" : "Synced live to Apple Watch"
            } else {
                lastStatus = payload.signedOut ? "Queued sign-out for Apple Watch" : "Queued sync for Apple Watch"
            }
        } catch {
            lastStatus = "Watch sync failed: \(error.localizedDescription)"
        }
    }

    /// Fast main-thread precheck so callers skip Keychain credential reads when no watch push is due.
    var needsSnapshotPush: Bool {
        guard WCSession.isSupported() else { return false }
        let session = WCSession.default
        guard session.activationState == .activated, session.isPaired, session.isWatchAppInstalled else { return false }
        return Date().timeIntervalSince(lastSnapshotPushAt) >= 45.0
    }

    func pushSnapshotIfNeeded(_ snapshot: WidgetSnapshot, credentials: WatchCredentialPayload?) {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        guard session.activationState == .activated, session.isPaired, session.isWatchAppInstalled else { return }
        let now = Date()
        guard now.timeIntervalSince(lastSnapshotPushAt) >= 45.0 else { return }
        guard let snapData = try? JSONEncoder().encode(snapshot) else { return }

        var context: [String: Any] = [Self.snapshotKey: snapData]
        if let credentials, let credData = try? JSONEncoder().encode(credentials) {
            context[Self.credentialsKey] = credData
            lastCredentialsPayloadData = credData
        } else if let existingCred = lastCredentialsPayloadData {
            context[Self.credentialsKey] = existingCred
        }
        if (try? session.updateApplicationContext(context)) != nil {
            lastSnapshotPushAt = now
        }
    }

    func clearWatchCredentials() {
        lastCredentialsPayloadData = nil
        let wipe = WatchCredentialPayload(signedOut: true)
        pushCredentials(wipe, snapshot: nil, force: true)
    }

    func pushDoorbellAlert(cameraName: String, quickReplies: [String], porchLightId: String) {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        guard session.activationState == .activated, session.isPaired, session.isWatchAppInstalled else { return }
        let payload: [String: Any] = [
            Self.doorbellKey: [
                "ts": Int64(Date().timeIntervalSince1970 * 1000),
                "cameraName": cameraName,
                "quickReplies": quickReplies,
                "porchLightId": porchLightId,
            ]
        ]
        if session.isReachable {
            session.sendMessage(payload, replyHandler: nil, errorHandler: nil)
        }
        try? session.updateApplicationContext(payload.merging(session.applicationContext) { new, _ in new })
    }

    private func refreshSessionState(_ session: WCSession) {
        isPaired = session.isPaired
        isWatchAppInstalled = session.isWatchAppInstalled
        isReachable = session.isReachable
    }
}

extension WatchConnectivityBridge: WCSessionDelegate {
    nonisolated func session(
        _ session: WCSession,
        activationDidCompleteWith activationState: WCSessionActivationState,
        error: Error?
    ) {
        let paired = session.isPaired
        let installed = session.isWatchAppInstalled
        let reachable = session.isReachable
        Task { @MainActor [weak self] in
            guard let self else { return }
            self.isPaired = paired
            self.isWatchAppInstalled = installed
            self.isReachable = reachable
            if activationState == .activated && paired && installed {
                await self.onSyncRequested?()
            }
        }
    }

    nonisolated func sessionDidBecomeInactive(_ session: WCSession) {}

    nonisolated func sessionDidDeactivate(_ session: WCSession) {
        session.activate()
    }

    nonisolated func sessionWatchStateDidChange(_ session: WCSession) {
        let paired = session.isPaired
        let installed = session.isWatchAppInstalled
        let reachable = session.isReachable
        Task { @MainActor [weak self] in
            guard let self else { return }
            self.isPaired = paired
            self.isWatchAppInstalled = installed
            self.isReachable = reachable
            if paired && installed {
                await self.onSyncRequested?()
            }
        }
    }

    nonisolated func sessionReachabilityDidChange(_ session: WCSession) {
        let reachable = session.isReachable
        Task { @MainActor [weak self] in
            self?.isReachable = reachable
        }
    }

    nonisolated func session(_ session: WCSession, didReceiveMessage message: [String: Any]) {
        if message[Self.requestSyncKey] != nil {
            Task { @MainActor [weak self] in
                await self?.onSyncRequested?()
            }
        }
    }

    nonisolated func session(
        _ session: WCSession,
        didReceiveMessage message: [String: Any],
        replyHandler: @escaping ([String: Any]) -> Void
    ) {
        if message[Self.requestSyncKey] != nil {
            replyHandler(["ack": true])
            Task { @MainActor [weak self] in
                await self?.onSyncRequested?()
            }
        } else {
            replyHandler([:])
        }
    }
}
