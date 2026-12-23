import Foundation
#if canImport(ActivityKit)
import ActivityKit

@available(iOS 16.2, *)
public struct HouseActivityAttributes: ActivityAttributes {
    public struct ContentState: Codable, Hashable, Sendable {
        public var statusLine: String
        public var subtitle: String
        public var progress: Double?
        public var badge: String

        public init(
            statusLine: String,
            subtitle: String,
            progress: Double? = nil,
            badge: String = ""
        ) {
            self.statusLine = statusLine
            self.subtitle = subtitle
            self.progress = progress
            self.badge = badge
        }
    }

    public var kind: String
    public var title: String
    public var deepLinkRoute: String

    public init(kind: String, title: String, deepLinkRoute: String) {
        self.kind = kind
        self.title = title
        self.deepLinkRoute = deepLinkRoute
    }
}
#endif
