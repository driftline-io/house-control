import SwiftUI
import HouseCore

/// Round/compact watchOS coordinated Alert Calls section with Hold-to-Confirm on sensitive actions.
struct WatchAlertCallsSection: View {
    @Environment(WatchAppModel.self) private var model

    var body: some View {
        ForEach(model.activeAlertCalls) { call in
            Section(call.title) {
                let subtitle = call.state == .ringing
                    ? call.body
                    : AlertCallsAndPairing.formatAnsweredElsewhereNotice(state: call.state, answeredByName: call.answeredByName)
                Text(subtitle)
                    .font(.caption2)
                    .foregroundStyle(call.state == .answered ? .green : .secondary)

                if call.state == .ringing {
                    Button {
                        model.answerAlertCall(call.callId)
                    } label: {
                        Label("Answer", systemImage: "phone.fill")
                            .foregroundStyle(.green)
                    }
                    Button {
                        model.declineAlertCall(call.callId)
                    } label: {
                        Label("Decline", systemImage: "phone.down.fill")
                            .foregroundStyle(.red)
                    }
                } else {
                    Button {
                        model.hangupAlertCall(call.callId)
                    } label: {
                        Label("End Call", systemImage: "phone.down.fill")
                            .foregroundStyle(.red)
                    }
                }

                if !model.isLockedDown {
                    ForEach(call.actions.prefix(4)) { act in
                        if AlertCallsAndPairing.isSensitiveAlertAction(act) {
                            WatchHoldToConfirmRow(
                                title: act.label,
                                subtitle: "Hold to confirm",
                                systemImage: "shield.fill",
                                tint: .yellow
                            ) {
                                model.runAlertAction(call.callId, actionId: act.id)
                            }
                            .listRowInsets(EdgeInsets())
                            .listRowBackground(Color.clear)
                        } else {
                            Button {
                                model.runAlertAction(call.callId, actionId: act.id)
                            } label: {
                                Label(act.label, systemImage: "bolt.fill")
                                    .font(.caption2)
                                    .foregroundStyle(.cyan)
                            }
                        }
                    }
                }
            }
        }
    }
}
