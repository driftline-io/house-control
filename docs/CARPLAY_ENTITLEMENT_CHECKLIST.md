# Apple CarPlay Entitlement & Driver Shortcuts Checklist

Apple requires explicit entitlement approval before CarPlay templates appear on consumer iPhones or TestFlight builds. This checklist tracks what is already implemented in code versus what requires Apple Developer Portal action.

## Already Implemented in Code
- `ios/HouseConsole/App/CarPlaySceneDelegate.swift`:
  - Separates connecting/loading state (`"Connecting to your home…"`) from Guest/Restricted session lockout and aligns tabs with the consolidated v0.22.0 Spaces (`Home Today`, `Living`, `Security`, `Energy` / quick Arrival & Departure actions).
  - Enforces `app.signedIn` check before exposing home controls.
  - Blocks remote lock, door, gate, and alarm actions when `isSelfAwayFromHome` is true.
  - Clamps `CPListTemplate.maximumItemCount` and `CPTabBarTemplate.maximumTabCount` to system limits.
- `ios/HouseConsole/HouseConsoleApp.swift` & `Info.plist`:
  - Initializes `AppState.shared` in `init()` and sets `UIApplicationSupportsMultipleScenes = true`.
  - Ships `HouseShortcutsProvider` Siri App Intents (`v0.22.0`) for hands-free Goodnight / Leaving / Arrival routines without requiring the gated CarPlay entitlement.

## Manual Apple Developer Portal Steps
1. Submit the **CarPlay App Request** at Apple Developer (`developer.apple.com/contact/carplay/`) under the **Communication / Smart Home** or **Quick Action** category (note: Apple tightly gates general smart-home templates; justify hands-free safety actions such as garage/gate status, "Arriving Home" / "Leaving Home" scenes, and doorbell announcements).
2. Once approved, enable the assigned entitlement (e.g. `com.apple.developer.carplay-quick-ordering` or approved template entitlement) on the App ID in **Certificates, Identifiers & Profiles**.
3. Regenerate provisioning profiles for Release and TestFlight, rebuild in Xcode, and add the matching entitlement key to `ios/HouseConsole/HouseConsole.entitlements`.
4. Verify in Xcode's **CarPlay Simulator** (plus a physical vehicle head unit) across signed-out, loading, restricted/guest, away-from-home, and at-home states.

## Un-Gated Driver Fallback (Available Without CarPlay Entitlement)
Even while awaiting CarPlay entitlement review, iOS drivers can trigger safe home actions hands-free via:
- **App Intents / Siri Shortcuts** (voice commands via steering-wheel button — works immediately on CarPlay and AirPods without a CarPlay entitlement).
- **Home Screen & Lock Screen Widgets (`HouseWidgets`)** for glanceable status when parked.
- **Control Center / Action Button shortcuts** mapped to `Arriving Home`, `Leaving Home`, or `All Lights Off`.
