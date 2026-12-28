import Foundation
import AudioToolbox
import CoreBluetooth
import Observation
import UIKit
import HouseCore

/// Foreground-only on-demand BLE "Hotter / Colder" proximity radar scanner (#17).
/// Strictly avoids background scanning: starts CoreBluetooth only when the user opens
/// the Find Nearby sheet and stops immediately on dismiss or deinit.
@MainActor
@Observable
final class BleProximityScanner: NSObject {

    struct DiscoveredPeripheral: Identifiable, Equatable {
        let id: UUID
        let name: String
        var rawRssi: Int
        var lastSeenMs: Int64
        var connectable: Bool
    }

    var discovered: [DiscoveredPeripheral] = []
    var selectedId: UUID? = nil
    var reading: BleReadingState = BleReadingState()
    var scanning: Bool = false
    var connectedActiveRssi: Bool = false
    var audioEnabled: Bool = true
    var authorizationIssue: String? = nil

    private var central: CBCentralManager?
    private var peripheralsById: [UUID: CBPeripheral] = [:]
    private var connectedPeripheral: CBPeripheral?
    private var filterHint: String = ""
    private var rssiPollTask: Task<Void, Never>?
    private var pulseTask: Task<Void, Never>?
    private let impactGenerator = UIImpactFeedbackGenerator(style: .medium)

    func start(filterHint: String = "") {
        self.filterHint = filterHint.trimmingCharacters(in: .whitespacesAndNewlines)
        authorizationIssue = nil
        if central == nil {
            central = CBCentralManager(delegate: self, queue: nil)
        } else if central?.state == .poweredOn {
            beginScanning()
        }
        startPulseAndStaleLoops()
    }

    func select(_ target: DiscoveredPeripheral) {
        selectedId = target.id
        reading = BleProximityTracker.ingestRssi(
            previous: BleReadingState(),
            rawRssi: target.rawRssi,
            nowMs: Int64(Date().timeIntervalSince1970 * 1000)
        )
        disconnectCurrentPeripheral()
        guard target.connectable, let p = peripheralsById[target.id], let central, central.state == .poweredOn else {
            return
        }
        p.delegate = self
        central.connect(p, options: nil)
    }

    func stop() {
        rssiPollTask?.cancel()
        rssiPollTask = nil
        pulseTask?.cancel()
        pulseTask = nil
        central?.stopScan()
        scanning = false
        disconnectCurrentPeripheral()
    }

    private func disconnectCurrentPeripheral() {
        connectedActiveRssi = false
        if let p = connectedPeripheral {
            central?.cancelPeripheralConnection(p)
            p.delegate = nil
        }
        connectedPeripheral = nil
    }

    private func beginScanning() {
        guard let central, central.state == .poweredOn else { return }
        scanning = true
        central.scanForPeripherals(
            withServices: nil,
            options: [CBCentralManagerScanOptionAllowDuplicatesKey: true]
        )
    }

    private func startPulseAndStaleLoops() {
        pulseTask?.cancel()
        pulseTask = Task { [weak self] in
            while let self, !Task.isCancelled {
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                if self.selectedId != nil {
                    self.reading = BleProximityTracker.evaluateFreshness(self.reading, nowMs: nowMs)
                }
                if self.audioEnabled,
                   self.selectedId != nil,
                   let waitSec = BleProximityTracker.beepIntervalSeconds(zone: self.reading.zone, smoothedRssi: self.reading.smoothedRssi) {
                    self.impactGenerator.impactOccurred(intensity: self.reading.zone == .rightHere ? 1.0 : 0.65)
                    AudioServicesPlaySystemSound(1104)
                    try? await Task.sleep(for: .milliseconds(Int(waitSec * 1000)))
                } else {
                    try? await Task.sleep(for: .milliseconds(250))
                }
            }
        }
    }

    private func startConnectedRssiPolling() {
        rssiPollTask?.cancel()
        rssiPollTask = Task { [weak self] in
            while let self, !Task.isCancelled, let p = self.connectedPeripheral {
                p.readRSSI()
                try? await Task.sleep(for: .milliseconds(380))
            }
        }
    }
}

extension BleProximityScanner: CBCentralManagerDelegate {
    nonisolated func centralManagerDidUpdateState(_ central: CBCentralManager) {
        let state = central.state
        Task { @MainActor [weak self] in
            guard let self else { return }
            switch state {
            case .poweredOn:
                self.authorizationIssue = nil
                self.beginScanning()
            case .unauthorized:
                self.scanning = false
                self.authorizationIssue = "Bluetooth access denied — enable Bluetooth for House Control in iOS Settings."
            case .poweredOff:
                self.scanning = false
                self.authorizationIssue = "Bluetooth is turned off on this device."
            case .unsupported:
                self.scanning = false
                self.authorizationIssue = "Bluetooth LE is unavailable on this device."
            default:
                break
            }
        }
    }

    nonisolated func centralManager(
        _ central: CBCentralManager,
        didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi RSSI: NSNumber
    ) {
        let rssiVal = RSSI.intValue
        guard rssiVal < 0 && rssiVal >= -120 else { return }
        let uuid = peripheral.identifier
        let advName = (advertisementData[CBAdvertisementDataLocalNameKey] as? String)
            ?? peripheral.name
            ?? "Bluetooth Device"
        let connectable = (advertisementData[CBAdvertisementDataIsConnectable] as? Bool) ?? false
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        Task { @MainActor [weak self] in
            guard let self else { return }
            self.peripheralsById[uuid] = peripheral
            if let idx = self.discovered.firstIndex(where: { $0.id == uuid }) {
                self.discovered[idx].rawRssi = rssiVal
                self.discovered[idx].lastSeenMs = nowMs
                if self.discovered[idx].name == "Bluetooth Device" && advName != "Bluetooth Device" {
                    self.discovered[idx] = DiscoveredPeripheral(
                        id: uuid,
                        name: advName,
                        rawRssi: rssiVal,
                        lastSeenMs: nowMs,
                        connectable: connectable
                    )
                }
            } else {
                self.discovered.append(DiscoveredPeripheral(
                    id: uuid,
                    name: advName,
                    rawRssi: rssiVal,
                    lastSeenMs: nowMs,
                    connectable: connectable
                ))
            }
            self.discovered.sort { $0.rawRssi > $1.rawRssi }
            if self.discovered.count > 40 {
                self.discovered = Array(self.discovered.prefix(40))
            }

            if self.selectedId == nil && !self.filterHint.isEmpty &&
                advName.localizedCaseInsensitiveContains(self.filterHint) {
                self.selectedId = uuid
            }
            if self.selectedId == uuid && !self.connectedActiveRssi {
                self.reading = BleProximityTracker.ingestRssi(
                    previous: self.reading,
                    rawRssi: rssiVal,
                    nowMs: nowMs
                )
            }
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        Task { @MainActor [weak self] in
            guard let self, self.selectedId == peripheral.identifier else { return }
            self.connectedPeripheral = peripheral
            self.connectedActiveRssi = true
            self.startConnectedRssiPolling()
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        Task { @MainActor [weak self] in
            guard let self, self.connectedPeripheral?.identifier == peripheral.identifier else { return }
            self.connectedPeripheral = nil
            self.connectedActiveRssi = false
            self.rssiPollTask?.cancel()
        }
    }
}

extension BleProximityScanner: CBPeripheralDelegate {
    nonisolated func peripheral(_ peripheral: CBPeripheral, didReadRSSI RSSI: NSNumber, error: Error?) {
        guard error == nil else { return }
        let val = RSSI.intValue
        guard val < 0 && val >= -120 else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        Task { @MainActor [weak self] in
            guard let self, self.selectedId == peripheral.identifier else { return }
            self.reading = BleProximityTracker.ingestRssi(
                previous: self.reading,
                rawRssi: val,
                nowMs: nowMs,
                fromConnectedPeripheral: true
            )
        }
    }
}
