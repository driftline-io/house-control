import Foundation
import WatchKit
import HouseCore

/// Coordinated Alert Calls & concise living-room glance helpers kept in an extension
/// so `WatchAppModel.swift` stays under its file-size ceiling.
extension WatchAppModel {
    var activeAlertCalls: [AlertCallsAndPairing.AlertCallSnapshot] {
        guard !isLockedDown else { return [] }
        return (haState.haBrainState?.alertCalls.active ?? []).filter { $0.state.isActive }
    }

    var livingRoomGlanceLine: String {
        var parts: [String] = []
        if !isRestrictedSession {
            let unlocked = locks.filter { $0.state != "locked" }.count
            if unlocked > 0 { parts.append("\(unlocked) unlocked") }
        }
        if !activeTimers.isEmpty {
            parts.append("\(activeTimers.count) timer\(activeTimers.count == 1 ? "" : "s")")
        }
        return parts.joined(separator: " · ")
    }

    func answerAlertCall(_ callId: String) {
        sendAlertCommand(AlertCallsAndPairing.cmdAlertAnswer, payload: ["call_id": .string(callId), "device_id": .string("watch")], toast: "Answered")
    }

    func declineAlertCall(_ callId: String) {
        sendAlertCommand(AlertCallsAndPairing.cmdAlertDecline, payload: ["call_id": .string(callId), "device_id": .string("watch")], toast: "Declined")
    }

    func hangupAlertCall(_ callId: String) {
        sendAlertCommand(AlertCallsAndPairing.cmdAlertHangup, payload: ["call_id": .string(callId), "device_id": .string("watch")], toast: "Ended")
    }

    func runAlertAction(_ callId: String, actionId: String) {
        guard !isLockedDown else { return }
        sendAlertCommand(AlertCallsAndPairing.cmdAlertRunAction, payload: ["call_id": .string(callId), "device_id": .string("watch"), "action_id": .string(actionId)], toast: "Action sent")
    }

    private func sendAlertCommand(_ type: String, payload: JSONObject, toast: String) {
        WKInterfaceDevice.current().play(.click)
        Task { [weak self] in
            guard let self else { return }
            do {
                _ = try await self.ha.call(type, extra: payload)
                self.showToast(toast)
            } catch {
                self.showToast("Failed")
            }
        }
    }
}
