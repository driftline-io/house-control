import SwiftUI
import WidgetKit

@main
struct HouseWidgetsBundle: WidgetBundle {
    var body: some Widget {
        HouseStatusWidget()
        HouseEnergyWidget()
        if #available(iOS 18.0, *) {
            AllLightsOffControlWidget()
            GoodnightControlWidget()
        }
        #if canImport(ActivityKit)
        if #available(iOS 16.2, *) {
            HouseLiveActivityWidget()
        }
        #endif
    }
}
