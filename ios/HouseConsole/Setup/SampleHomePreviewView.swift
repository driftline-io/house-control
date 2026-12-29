import SwiftUI
import HouseCore

/// Interactive offline preview letting first-time users explore House Control
/// without connecting to a live Home Assistant server.
struct SampleHomePreviewView: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var sample = SampleHomeCatalog.SampleHomeState()

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        WcCard(padding: 16, activeTint: t.accent2) {
                            VStack(alignment: .leading, spacing: 6) {
                                WcSectionHeader("Sample Home Preview", subtitle: "Offline sandbox — no Home Assistant required")
                                Text(sample.statusMessage)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.accent2)
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Comfort Profiles")
                                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                                    ForEach(["home", "eco", "night", "away"], id: \.self) { profile in
                                        WcChip(
                                            profile.capitalized,
                                            active: sample.activeProfile == profile,
                                            activeColor: t.accent
                                        ) {
                                            sample = SampleHomeCatalog.applyProfile(sample, profile: profile)
                                        }
                                    }
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Safety & Bedtime")
                                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                                    WcChip(
                                        sample.frontDoorLocked ? "Front Door Locked" : "Front Door Unlocked",
                                        symbol: sample.frontDoorLocked ? "lock.fill" : "lock.open.fill",
                                        active: !sample.frontDoorLocked,
                                        activeColor: t.alert
                                    ) {
                                        sample = SampleHomeCatalog.toggleFrontDoorLock(sample)
                                    }
                                    WcChip("Bedtime Quiet Check", symbol: "moon.zzz.fill", active: true, activeColor: t.accent2) {
                                        sample = SampleHomeCatalog.runBedtimeCheck(sample)
                                    }
                                }
                                if sample.bedroomTvAwake {
                                    Text("Notice: Kids Bedroom streamer is still awake.")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.amber)
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Sample Lights")
                                ForEach(sample.lights) { light in
                                    Button {
                                        Haptics.light()
                                        sample = SampleHomeCatalog.toggleLight(sample, lightId: light.id)
                                    } label: {
                                        HStack(spacing: 12) {
                                            Image(systemName: light.isOn ? "lightbulb.fill" : "lightbulb")
                                                .foregroundStyle(light.isOn ? t.amber : t.inkMuted)
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(light.name)
                                                    .font(WcFont.bodySmSemi)
                                                    .foregroundStyle(t.ink)
                                                Text("\(light.room) · \(light.isOn ? "\(light.brightnessPct)%" : "Off")")
                                                    .font(WcFont.micro)
                                                    .foregroundStyle(t.inkMuted)
                                            }
                                            Spacer()
                                            StatusBadge(
                                                text: light.isOn ? "ON" : "OFF",
                                                color: light.isOn ? t.amber : t.inkDim
                                            )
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
            .navigationTitle("Try Sample Home")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                        .font(WcFont.bodySmSemi)
                }
            }
        }
    }
}
