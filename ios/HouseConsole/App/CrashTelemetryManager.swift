import Foundation
import MetricKit
import Observation
import UIKit
import HouseCore

nonisolated(unsafe) private var activeCrashVault: CrashVaultStore?

private func uncaughtObjCExceptionHandler(_ exception: NSException) {
    guard let vault = activeCrashVault else { return }
    let symbols = exception.callStackSymbols.joined(separator: "\n")
    let info = Bundle.main.infoDictionary
    let version = info?["CFBundleShortVersionString"] as? String ?? "1.0"
    let build = info?["CFBundleVersion"] as? String ?? "1"
    vault.save(
        CrashReport(
            kind: "uncaught",
            platform: "ios",
            appVersion: version,
            buildNumber: build,
            osVersion: "iOS",
            deviceModel: "Apple",
            exceptionType: exception.name.rawValue,
            message: exception.reason ?? "Uncaught Objective-C exception",
            stackTrace: symbols,
            breadcrumbs: vault.currentBreadcrumbs()
        )
    )
}

/// iOS crash capture, MetricKit diagnostic subscriber, unexpected termination detector,
/// breadcrumb ring buffer, and opt-in Sentry Envelope / webhook uploader.
@MainActor
@Observable
final class CrashTelemetryManager: NSObject, MXMetricManagerSubscriber {
    static let shared = CrashTelemetryManager()

    private(set) var reports: [CrashReport] = []
    private(set) var isUploading = false
    private(set) var lastUploadSummary: String?

    nonisolated let vault: CrashVaultStore
    private var started = false
    private weak var appState: AppState?

    private override init() {
        let support = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)
            .first ?? FileManager.default.temporaryDirectory
        let dir = support.appendingPathComponent("HouseTelemetry", isDirectory: true)
        let store = CrashVaultStore(directoryURL: dir)
        self.vault = store
        activeCrashVault = store
        super.init()
        self.reports = store.listReports()
    }

    var appVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0"
    }

    var buildNumber: String {
        Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
    }

    var osVersion: String {
        let v = ProcessInfo.processInfo.operatingSystemVersion
        return "iOS \(v.majorVersion).\(v.minorVersion).\(v.patchVersion)"
    }

    var deviceModel: String {
        UIDevice.current.model
    }

    func start(appState: AppState) {
        self.appState = appState
        guard !started else { return }
        started = true

        vault.addBreadcrumb(category: "lifecycle", message: "iOS launch \(appVersion) (\(buildNumber))")
        vault.startSessionMarkerAndCheckUncleanExit(
            platform: "ios",
            appVersion: appVersion,
            buildNumber: buildNumber,
            osVersion: osVersion,
            deviceModel: deviceModel
        )
        NSSetUncaughtExceptionHandler(uncaughtObjCExceptionHandler)
        MXMetricManager.shared.add(self)
        refreshReports()

        if appState.config.crashTelemetryEnabled {
            Task { [weak self] in
                await self?.uploadPendingIfEnabled()
            }
        }
    }

    func handleScenePhaseChange(_ phase: String) {
        vault.addBreadcrumb(category: "scene", message: "Scene phase -> \(phase)")
        if phase == "background" {
            vault.markCleanExitOrBackground()
        } else if phase == "active" {
            vault.startSessionMarkerAndCheckUncleanExit(
                platform: "ios",
                appVersion: appVersion,
                buildNumber: buildNumber,
                osVersion: osVersion,
                deviceModel: deviceModel
            )
            refreshReports()
        }
    }

    func addBreadcrumb(category: String, message: String) {
        vault.addBreadcrumb(category: category, message: message)
    }

    func recordTestDiagnostic() {
        let report = CrashReport(
            kind: "test",
            platform: "ios",
            appVersion: appVersion,
            buildNumber: buildNumber,
            osVersion: osVersion,
            deviceModel: deviceModel,
            exceptionType: "HouseConsole.DiagnosticCheck",
            message: "Manual diagnostic test triggered from Settings (redacted, local-only unless enabled).",
            stackTrace: Thread.callStackSymbols.prefix(20).joined(separator: "\n"),
            breadcrumbs: vault.currentBreadcrumbs()
        )
        vault.save(report)
        refreshReports()
    }

    func clearReports() {
        vault.clearReports()
        lastUploadSummary = nil
        refreshReports()
    }

    func refreshReports() {
        reports = vault.listReports()
    }

    func buildRedactedSupportBundle() -> String {
        let cfg = appState?.config ?? AppConfig()
        let prefs = appState?.unitPrefs ?? .metric
        return vault.buildRedactedSupportBundle(
            config: cfg,
            unitPrefs: prefs,
            appVersion: appVersion,
            buildNumber: buildNumber,
            osVersion: osVersion,
            deviceModel: deviceModel
        )
    }

    func uploadPendingIfEnabled() async {
        guard let appState, !isUploading else { return }
        isUploading = true
        defer { isUploading = false }
        let uploaded = await vault.uploadPendingIfEnabled(
            http: appState.http,
            config: appState.config,
            appVersion: appVersion
        )
        if uploaded > 0 {
            lastUploadSummary = "Uploaded \(uploaded) redacted diagnostic report(s)."
        }
        refreshReports()
    }

    nonisolated func recordUncaughtObjCException(name: String, reason: String, stack: String) {
        let v = appVersionDirect()
        vault.save(
            CrashReport(
                kind: "uncaught",
                platform: "ios",
                appVersion: v.version,
                buildNumber: v.build,
                osVersion: "iOS",
                deviceModel: "Apple",
                exceptionType: name,
                message: reason,
                stackTrace: stack,
                breadcrumbs: vault.currentBreadcrumbs()
            )
        )
    }

    nonisolated private func appVersionDirect() -> (version: String, build: String) {
        let v = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0"
        let b = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
        return (v, b)
    }

    // MARK: - MXMetricManagerSubscriber

    nonisolated func didReceive(_ payloads: [MXDiagnosticPayload]) {
        guard !payloads.isEmpty else { return }
        let v = appVersionDirect()
        for payload in payloads.prefix(5) {
            let json = String(data: payload.jsonRepresentation(), encoding: .utf8) ?? "{}"
            vault.save(
                CrashReport(
                    kind: "metric_diagnostic",
                    platform: "ios",
                    appVersion: v.version,
                    buildNumber: v.build,
                    osVersion: "iOS",
                    deviceModel: "Apple",
                    exceptionType: "MetricKit.DiagnosticPayload",
                    message: "Apple MetricKit crash/hang diagnostic payload captured.",
                    stackTrace: json,
                    breadcrumbs: vault.currentBreadcrumbs()
                )
            )
        }
        Task { @MainActor in
            self.refreshReports()
            if self.appState?.config.crashTelemetryEnabled == true {
                await self.uploadPendingIfEnabled()
            }
        }
    }

    nonisolated func didReceive(_ payloads: [MXMetricPayload]) {
        // Performance histograms are intentionally ignored to keep local vault focused on crashes/diagnostics.
    }
}
