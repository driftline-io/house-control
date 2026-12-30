import XCTest
@testable import HouseCore

final class VehicleGarageRemindersTests: XCTestCase {
    func testRemindersOrderOverdueDueSoonAndOk() {
        let cal = Calendar(identifier: .gregorian)
        let today = cal.date(from: DateComponents(year: 2026, month: 12, day: 31))!
        let meta = EvGarageMeta(
            powertrain: "ice",
            manualOnly: true,
            licensePlate: "XYZ999",
            bluetoothDeviceName: "RAV4",
            serviceDueDateIso: "2026-12-25",
            serviceDueOdometerKm: 50_400,
            regoDueDateIso: "2027-01-10",
            insuranceDueDateIso: "2027-08-01"
        )
        let items = VehicleGarageReminders.evaluateReminders(meta: meta, currentOdometerKm: 50_000, today: today)
        XCTAssertEqual(items.count, 4)
        XCTAssertEqual(items[0].kind, "service_date")
        XCTAssertEqual(items[0].urgency, .overdue)
        XCTAssertEqual(items[1].urgency, .dueSoon)
        XCTAssertEqual(items[2].urgency, .dueSoon)
        XCTAssertEqual(items[3].urgency, .ok)
    }

    func testBluetoothNameMatchingAndMapsUrl() {
        XCTAssertTrue(VehicleGarageReminders.matchesCarBluetoothName(configuredName: "Mazda CX-5", deviceName: "MAZDA CX-5 Audio"))
        XCTAssertFalse(VehicleGarageReminders.matchesCarBluetoothName(configuredName: "Tesla", deviceName: "AirPods"))
        let url = VehicleGarageReminders.buildAppleMapsURL(lat: -33.86, lon: 151.20, label: "SUV")
        XCTAssertNotNil(url)
        XCTAssertTrue(url!.absoluteString.contains("maps.apple.com"))
    }
}
