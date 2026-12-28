# House Control (iOS, iPadOS & watchOS — Native Swift)

Native SwiftUI (iOS 17+ / iPadOS 17+ / watchOS 10+, Swift 6 strict concurrency) client for Home Assistant with full iPhone, iPad, and Apple Watch parity against the Android & Wear OS apps. Shares the exact same `SharedHomeConfig` and `house_console_intercom` protocols with Android.

## Architecture & Targets
- **`Packages/HouseCore/`** — Pure Swift 6 package targeting iOS 17+, watchOS 10+, and macOS 14+ containing models, `Compressed` WebSocket delta stream, `HaSocket`, `HaAuth` (Long-Lived Access Token, OAuth2 IndieAuth, and encrypted `WatchCredentialPayload` sync), `AppConfigStore`, `Endpoints` (LAN/remote failover), `EntityAutoDetector`, `EntityResolver`, `UserAccessControl`, `PowerBreakdown`, `TariffCalculator`, `UnitSystem` (North America `°F`/`mi`/`mph`/`inHg`/`in`, 12h/24h clocks, & North American tariffs), `HouseStrings` (`Localizable.xcstrings`), `CrashTelemetry` (`TelemetryRedactor`, Sentry Envelope v7 & support bundles), `VehiclesEngine`, `FamilyLocatorEngine`, `NetworkEngine`, `SceneSnapshotter`, `AssistantEngines`, `WidgetSnapshot` / `SafetyAlertFilter` / `WidgetActionExecutor`, and XCTest unit tests.
- **`HouseConsole/`** — Native SwiftUI iPhone/iPad app target (including `WatchConnectivityBridge` for zero-typing Apple Watch sync):
  - Adaptive `ConsoleShell` (floating bottom pill dock / 88pt iPad rail) + **7 unified Spaces** (*Home*, *Rooms*, *Family*, *Security*, *Climate*, *Energy*, *Manage*) covering `Overview`, `Areas` + `AreaDetail`, `Lights`, `Climate`, `Covers`, `Devices`, `Cars`, `Family` with MapKit locator & foreground BLE Proximity Radar, `Network` topology, `Energy` with Swift Charts, `Weather` + Radar, `Security` + **Home Today** + 90s warm WebRTC/HLS `CameraStreamPool` + Frigate 24h clips, `Flows` + Timeline, `Calendar` + To-Do, `Media` + Library Browser.
  - House Assistant (Day Planner, natural-language Flow parser, Home Health scanner, Habits), AAC Voice Intercom (`AVAudioRecorder`/`AVPlayer`/`AVSpeechSynthesizer`), Shared Timers & Local Alarms (`UNUserNotificationCenter`), Quick Search, 6s Undo, and OLED Night Ambient Mode (`NightSkyCanvas`).
- **`HouseWidgets/`** — WidgetKit & iOS 18 Control Center extension target (`HouseStatusWidget`, `HouseEnergyWidget`, Lock Screen accessories, StandBy support, and iOS 18 `ControlWidget` buttons).
- **`HouseWatch/`** — Standalone watchOS 10+ Apple Watch app (`WKRunsIndependentlyOfCompanionApp = true`) with iPhone `WatchConnectivity` auto-sync + standalone URL/Token login fallback, direct Wi-Fi/LTE Home Assistant connection, Digital Crown brightness dimmer & ±0.5°C climate dial, Hold-to-Confirm protection on locks/alarm disarm/garage/EV unlock/frunk/trunk, Live Energy OLED gauges, EV controls, Security, Family presence, and watch dictation Voice Assist.
- **`HouseWatchWidgets/`** — watchOS WidgetKit extension providing **House Energy**, **House EV**, and **House Status** Watch Face Complications & Smart Stack widgets (`accessoryCircular`, `accessoryRectangular`, `accessoryCorner`, `accessoryInline`).
- **`Shared/`** — Shared `AppIntents` (`AllLightsOffIntent`, `TogglePrimaryLockIntent`, `GoodnightRoutineIntent`, `LeaveHomeRoutineIntent`, `HouseStatusSummaryIntent`, `OpenHouseConsoleIntent`) compiled into both `HouseConsole` and `HouseWidgets`.
- **`project.yml`** — [XcodeGen](https://github.com/yonaskolb/XcodeGen) specification generating `HouseConsole.xcodeproj`.

## Quick Start (macOS / Xcode 16+)
```bash
brew install xcodegen
cd ios
xcodegen generate
open HouseConsole.xcodeproj
```

### Physical Device & TestFlight Signing
1. Select your **Development Team** on both the `HouseConsole` and `HouseWidgets` targets in Xcode.
2. Ensure the **App Group** `group.com.houseconsole.shared` is registered under your Apple Developer account (or update the bundle prefix & group ID in `project.yml`, `HouseConsole.entitlements`, `HouseWidgets.entitlements`, and `HouseSharedGroup.suiteName`).
3. *(Optional)* Add a shared Keychain Access Group to both targets and pass `accessGroup:` to `KeychainSecretStore` if you want background Widget/Control Center buttons to authenticate directly when the app process is terminated on a physical device.
4. For wall-mounted iPads, enable iOS **Guided Access** alongside House Control's **Keep Screen Awake** and **Auto Night Ambient** settings.

## Running Tests
On macOS:
```bash
cd ios/Packages/HouseCore
swift test --parallel
```

On Linux (via Docker):
```bash
docker run --rm -v "$(pwd)/ios/Packages/HouseCore:/pkg:ro" -w /tmp/work swift:6.0 \
  bash -c 'cp -r /pkg /tmp/work/HouseCore && cd /tmp/work/HouseCore && swift test --parallel'
```
