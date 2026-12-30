<p align="center">
  <a href="#quick-start">
    <img src="docs/brand/hero-v3.svg" alt="House Control — Native Home Assistant apps for every screen in the house" width="100%" />
  </a>
</p>

<table>
<tr>
<td align="center" width="33%"><a href="#quick-start"><img src="docs/brand/nav-quickstart.svg" width="100%" alt="Quick Start" /></a></td>
<td align="center" width="33%"><a href="#features-at-a-glance"><img src="docs/brand/nav-features.svg" width="100%" alt="Features" /></a></td>
<td align="center" width="33%"><a href="#live-demos"><img src="docs/brand/nav-demos.svg" width="100%" alt="Live Demos" /></a></td>
</tr>
<tr>
<td align="center" width="33%"><a href="ios/README.md"><img src="docs/brand/nav-apple.svg" width="100%" alt="iOS and Watch" /></a></td>
<td align="center" width="33%"><a href="#home-assistant-setup"><img src="docs/brand/nav-ha.svg" width="100%" alt="Home Assistant" /></a></td>
<td align="center" width="33%"><a href="#screenshots"><img src="docs/brand/nav-screenshots.svg" width="100%" alt="Screenshots" /></a></td>
</tr>
</table>

<p align="center">
  <a href="home-assistant/README.md"><img src="https://img.shields.io/badge/Home%20Assistant-Native-41BDF5?logo=home-assistant&logoColor=white" alt="Works with Home Assistant" /></a>
  <img src="https://img.shields.io/badge/Android-Kotlin%20%C2%B7%20Compose-2FD494?logo=android&logoColor=white" alt="Android Kotlin Jetpack Compose" />
  <img src="https://img.shields.io/badge/iOS%20%26%20Watch-Swift%206%20%C2%B7%20SwiftUI-649EFF?logo=apple&logoColor=white" alt="iOS Swift 6 SwiftUI" />
  <img src="https://img.shields.io/badge/Wear%20OS%20%C2%B7%20Google%20TV-Supported-F2AE30" alt="Wear OS and Google TV" />
  <img src="https://img.shields.io/badge/Android%20Auto-Supported-EC6E8A" alt="Android Auto" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-PolyForm%20Noncommercial-9387F7" alt="PolyForm Noncommercial License 1.0.0" /></a>
</p>

## One native app. Every screen in your home.

**House Control is a fast, calm, local-first native smart-home app for Home Assistant.** Connect once with your Home Assistant URL and token (or OAuth2) and your rooms, lights, solar/battery flow, climate, cameras, EVs, family locator, weather, calendars, and network appear automatically — across Android phones, wall tablets, Google TV, Wear OS, iPhone, iPad, Apple Watch, and Android Auto (CarPlay preview awaiting Apple entitlement). **Zero YAML dashboards required.**

<p align="center">
  <a href="#live-demos">
    <img src="docs/brand/hero.png" alt="House Control — App icon and native apps across Google TV, wall tablet, phone, and Wear OS" width="100%" />
  </a>
</p>

<p align="center"><img src="docs/brand/divider.svg" width="100%" height="6" alt="" /></p>

## Why House Control?

> | | |
> | --- | --- |
> | **Truly native, zero YAML** | Built natively in **Kotlin / Jetpack Compose** and **Swift 6 / SwiftUI** — instant startup, crisp 60 fps motion, and automatic entity discovery with zero dashboard YAML to maintain. |
> | **Built for real households** | One synced configuration adapts to wall tablets, phones, TVs, watches, and cars — with modes for families, guests, kids, seniors, renters, and pets. |
> | **Proactive, not cluttered** | Morning briefings, leaving checks, 24h **Energy Autopilot**, mould & condensation watch, and live AC auto-off countdowns surface only when they actually help. |
> | **Private & local-first** | Hardware-backed credentials (Keystore / Keychain), strict origin validation, local LAN pairing, and strictly opt-in redacted diagnostics. |

<p align="center"><img src="docs/brand/divider.svg" width="100%" height="6" alt="" /></p>

## Live Demos

| Wall Tablet (Light) | Phone (Dark) |
| :---: | :---: |
| ![Tablet walkthrough](docs/screenshots/demo-tablet.gif)<br>*Floorplan · Climate · Energy · Vehicles* · [HD MP4 (381 KB)](docs/screenshots/demo-tablet.mp4) | ![Phone walkthrough](docs/screenshots/demo-phone.gif)<br>*Overview · Floorplan · Climate · Energy · Vehicles* · [HD MP4 (402 KB)](docs/screenshots/demo-phone.mp4) |

### Ambient Mode · Google TV · Wear OS

<table>
<tr>
<td align="center" width="42%"><img src="docs/screenshots/demo-ambient.gif" width="100%" alt="Ambient modes walkthrough" /><br/><sub><strong>Ambient Mode (Wall Tablet)</strong><br/>Clock · Ken Burns Photos · Weather · Night Sky · Energy · Now Playing<br/><a href="docs/screenshots/demo-ambient.mp4">HD MP4 (648 KB)</a></sub></td>
<td align="center" width="40%"><img src="docs/screenshots/demo-tv.gif" width="100%" alt="Google TV walkthrough" /><br/><sub><strong>Google TV / Android TV (1080p)</strong><br/>Home · Cameras · Rooms &amp; Night Glow · Energy &amp; EV · Climate · Ambient<br/><a href="docs/screenshots/demo-tv.mp4">HD MP4 (926 KB)</a></sub></td>
<td align="center" width="18%"><img src="docs/screenshots/demo-wear.gif" width="100%" alt="Wear OS walkthrough" /><br/><sub><strong>Wear OS (OLED)</strong><br/>Hub · Lights · Dial · EV · Energy<br/><a href="docs/screenshots/demo-wear.mp4">HD MP4 (447 KB)</a></sub></td>
</tr>
</table>

<p align="center"><img src="docs/brand/divider.svg" width="100%" height="6" alt="" /></p>

## Features at a Glance

| Category | What you get |
| --- | --- |
| **Home & Design** | Customizable Overview grid, thumb-zone phone dock, wall-tablet rail, searchable Settings with category back stack, auto-hiding empty modules, Light/Dark/Dim/High-Contrast themes, US/AU/UK English variants, and metric/imperial units (`°F`/`°C`, `mi`/`km`, 12h/24h). |
| **Rooms & Lighting** | Auto-generated multi-floor 2D floorplans (*Rooms*, *Thermal*, *Power*, *Presence*, *Wi-Fi* heatmaps), whole-home dimmer, expandable rooms, **Gesture Pads** with soft fades, circadian warmth curve, and photo-to-room mood painter. |
| **Energy & EVs** | Live Solar / Battery / Grid / Home / EV flow, **Energy Watch** (`L1`/`L2`/`L3` fuse headroom bars, Today/Tomorrow spot pricing, gap-safe meter ledger & gas billing, Battery Arbitrage Plan), virtual power modeling (dynamic state estimation, standby load, room/category rollups, unaccounted load delta, cost badges), 24h **Energy Autopilot**, appliance watchdog, regional tariff presets, and dedicated EV dashboards. |
| **Climate & Air** | Works on any `climate.*` zone — live AC auto-off countdown timers, timed **Boost / Eco / Dry / Auto-Off** overrides, **Mould & Condensation Watch** with 1-tap fixes, and solar/tariff-aware pre-cool & pre-heat advice. |
| **Doorbell & Security** | Automatic live doorbell video call with 2-way talk, 1-tap door/gate opener, local visitor snapshots & **Front Door Visits**, Frigate NVR recorded clip timeline, **Rehearse Emergency** audit, spark-safe gas & offline hazard latching, 2s barge-in alarm bursts, quick & custom spoken replies, porch light controls, multi-camera wall & theater, and Hold-to-Confirm safety rings. |
| **Family & Living** | Built-in Family Locator (live map, reverse-geocoded place labels, distance/direction from home, GPS jitter filter, **BLE Proximity Radar**, **Who Can See Me**, Lost Phone ring, 1-tap Google/Apple/OSM links), **Home Maintenance Log**, **Care Log** (double-dose safety check), **family group & direct chat with quick replies and voice notes**, **Quiet Hours**, **Kitchen Fridge Board**, and Scoped Guest Passes. |
| **Automation & AI** | **Lighting Schedule Studio** (24h timeline, perceptual gamma fades, Smart Skip/Move, Shadow dry-run, deterministic vacation jitter), **"Kept Quiet" & manual-undo respect**, Natural rule builder, **Ghost Automations**, Compound Natural Concierge, tool-less **Prompt Injection Firewall**, `discover_and_validate.py` HA CLI, and opt-in local **MCP AI Gateway**. |
| **Network Telemetry** | Optical topology map (Light & Dark), **Hide Hardware IDs** (screen-share privacy masking), live WAN throughput & 30-minute sparkline, top bandwidth consumers, port/PoE gauges, Wi-Fi QR cards, and client directory. |
| **Access Control** | Per-user rules synced via Home Assistant to limit non-admin accounts (like a kid's phone) to chosen tabs, rooms, and devices — enforced across UI, widgets, tiles, and Assist. |
| **Wall Tablet & Ambient** | Burn-in shift, Lock Task kiosk mode, front-camera motion/face wake, Wi-Fi room positioning, offline alarms, optional LAN audio sync & peer kiosk calls, and 6 morphing Ambient screensavers (plus doorbell pop-in). |
| **BLE Occupancy Fusion &amp; Follow-Me Audio** | Multi-scanner Kalman + 3-sample median BLE &amp; IRK occupancy fusion across 5 per-area modes, per-person carry priority (`wearable > phone > handheld > docked`), `occupied_areas` room-aware Intercom targeting, and dwell-gated (`3–60s`) Follow-Me Music Assistant playback handoff. |
| **Panel Calibration, Repairs &amp; Backup** | 7-day HA Recorder illuminance auto-calibration for wall panels, native HA Repairs registry audit (`house_control`), secret-free `house_control.backup.v1` portable backup/restore, 8s Voice follow-up window, 6s WAN hysteresis waterfall, and read-only Grafana Sentinel alerts. |
| **Unified Room TV &amp; Voice Control** | Admin-configured Room TV bundles (`TV + Streamer + Remote + AVR + HDMI`), Observed/Inferred/Hybrid power truth flagging `"TV off · Streamer awake"`, dual-mode `house_control` RPCs + sleep timers, 3-mode / dual-pane Remote &amp; Favorites sheet, 80 ms debounced capped volume, and fail-closed presence-routed TV voice commands. |
| **Role-Aware Lighting, WLED &amp; Mood Sync** | Fixture Roles (`OVERHEAD`, `TV_BIAS`, `STRIP_ACCENT`, `PATHWAY`, `TASK`), uniform `fadeSec` fades, `_wled._tcp.` strict-RFC1918 discovery with Identify &amp; categorized gentle effects, session-only silence-frozen Music Sync DDP (`:4048`), album-art Music Mood Sync, and `MotionLevel.STILL` / developer-tools gating. |
| **Tactile Atelier &amp; Living Ripple Canvas** | Shared rotary detent physics (`WeightedRotaryDial`), 2 ms Quiet-Hours-aware PCM micro-clicks, `DirectPullSlattedBlind`, `MagneticDeadboltThrowControl`, sun/Kelvin `AmbientOptics` rim light, progressive `Approach &amp; Bloom` wake, iOS Ambient parity, and 2D floorplan *Paint Lights*, *Drag Audio*, &amp; *Domino Wave* modes. |
| **Tap-to-Enter Magic Pass** | Scoped HMAC-SHA256 guest passes (`hc1.<b64>.<sig>`) with QR &amp; NFC NDEF prep, mobile HTML portal with Wi-Fi card, strict domain/service/room allowlists blocking locks/alarms/cameras, clamped comfort/volume limits, expiry sweep, and 1-tap revocation. |
| **Private House Memory &amp; 48-Step Energy MPC** | 100% local, zero-subscription causal `explain_entity` provenance chains, FTS5 *While You Were Out* memory search, Home Dossier &amp; drift notes, RC thermal 48-step Energy MPC planner with 14-day counterfactual replay, Snap-Your-Bill tariff parser, and *Weekly Solar Payback Receipt*. |
| **Care Circle, Privacy Shield &amp; Safety Passport** | *Gentle Pulse* Dinner Bell, exact GF(256) 2-of-3 Household Heirloom Recovery, *Privacy Shield* (`0.0W Verified` camera cutoffs &amp; Silent Duress PIN), real iOS `SecTrust` SPKI TLS pinning, AES-256-GCM LAN peer intercom, and *Glasshouse Safety Passport* SHA-256 Merkle root. |
| **Coordinated Alert Calls, 10-Min QR Pairing &amp; Latency Diagnostics** | 100% local / UnifiedPush full-screen alerts with parallel HLS pre-warming, atomic first-to-answer cancel (*"Answered by …"*), timeout escalation, broadcast hazard confirm, 6 native presets with Speaker/Earpiece &amp; async snapshots, 10-minute single-use admin QR pairing (revocable per-device HA tokens), and opt-in NTP-anchored Doze/latency tracing. |
| **Two-Door Onboarding, Easy Read &amp; Pin-First SPKI TLS** | Two-Door Step 0 Setup Wizard, unified 3-tab *Invite to Home* dialog (*QR Device | LAN Transfer | Magic Pass*), hub-synced Home Dossier &amp; Floorplan pins, *Easy Read* `1.2s` hold-off controls, non-EV *Fuel &amp; Garage* view, *Something's Not Working* &amp; offline *Emergency Manual*, pin-first SPKI TLS auto-migration, `PBKDF2` Privacy Shield PINs, and full `MotionLevel.STILL` compliance. |

## Every Screen in the House

| Surface | Highlights |
| --- | --- |
| **Android Phone & Tablet** | Native Kotlin / Jetpack Compose console across **8 unified Spaces** (*Home*, *Rooms*, *Family*, *Security*, *Weather*, *Energy*, *Vehicles*, *Manage*) with phone bottom dock, tablet nav rail, **Setup Doctor**, Home Screen widgets, Android Auto (`HouseCarAppService`), and Play-Protect-safe sideload or store builds. |
| **Google TV / Android TV** (`tv/`) | 10-foot D-pad hub with LAN QR phone pairing, live 2×2/3×2 camera theater, animated energy conduits, dimming/climate controls, and native `DreamService` screensavers with live lyrics. |
| **Wear OS** (`wear/`) | Lean true-black OLED watch app with automatic phone sync, direct Wi-Fi/LTE HA connection, rotary dimmer & thermostat dial, EV/Energy/Security/Family, voice assist, Tile & Complications. |
| **iOS, iPadOS & watchOS** (`ios/`) | Native Swift 6 / SwiftUI apps sharing the same household config — **8 unified Spaces** (*Home*, *Rooms*, *Family*, *Security*, *Weather*, *Energy*, *Vehicles*, *Manage*), MapKit Family Locator, foreground **BLE Proximity Radar**, Frigate clip timeline, Live Activities, CarPlay preview (entitlement pending), Apple Watch app, and Smart Stack widgets. |

<p align="center"><img src="docs/brand/divider.svg" width="100%" height="6" alt="" /></p>

## Quick Start

<details open>
<summary><strong>Android (Phone, Wall Tablet, Wear OS & Google TV)</strong> — JDK 17+ &amp; Android SDK</summary>

1. Add `local.properties` in the project root:
   ```properties
   sdk.dir=/path/to/android/sdk
   # Optional:
   # app.applicationId=com.yourname.houseconsole
   # app.keystoreProperties=/path/to/keystore.properties
   ```
2. Build &amp; test:
   ```bash
   ./gradlew :app:testPhoneDebugUnitTest :app:assemblePhoneDebug :app:assembleKioskDebug
   ```
3. Install:
   ```bash
   adb install -r app/build/outputs/apk/phone/debug/app-phone-debug.apk   # Phone
   adb install -r app/build/outputs/apk/kiosk/debug/app-kiosk-debug.apk   # Wall Tablet
   ```
4. Launch the app and follow the **Setup Wizard** to connect Home Assistant.

```bash
./release.sh              # Build all 4 editions (to $HOUSE_RELEASE_DIR or ./dist)
./release.sh --phone      # Phone only (also: --kiosk, --wear, --tv, --play-aab)
./release.sh --all --debug
```

| Edition | Output | Target | Notes |
| --- | --- | --- | --- |
| **Kiosk** | `house.apk` + `version.json` | Wall tablets | Kiosk lock task, notification listener, home launcher, front-camera motion wake. |
| **Phone** | `house-phone.apk` + `version-phone.json` | Phones | Play-Protect-friendly sideload build with OTA updates and Wear OS sync. |
| **Wear OS** | `house-wear.apk` + `version-wear.json` | Wear OS 3+ | Lean standalone watch app with Tile &amp; Complications (no Media3/CameraX). |
| **Google TV** | `house-tv.apk` + `version-tv.json` | Android TV / Google TV | 10-foot UI, LAN QR pairing, camera theater, and `DreamService` screensaver. |

</details>

<details>
<summary><strong>iOS, iPadOS &amp; Apple Watch</strong> (<code>ios/</code>) — Swift 6 &amp; SwiftUI</summary>

Backed by [`HouseCore`](ios/Packages/HouseCore/), sharing the same Home Assistant config and WebSocket protocol as Android.

```bash
brew install xcodegen
cd ios && xcodegen generate && open HouseConsole.xcodeproj   # macOS + Xcode 16+
cd ios/Packages/HouseCore && swift test --parallel           # Unit tests
```

See [`ios/README.md`](ios/README.md) for layout and Docker test instructions.

</details>

<p align="center"><img src="docs/brand/divider.svg" width="100%" height="6" alt="" /></p>

## Home Assistant Setup

No YAML is required to get started — connect with your Home Assistant URL and a **Long-Lived Access Token** (Profile → Security → Long-lived access tokens) or OAuth2, and your rooms, lights, climate, covers, cameras, people, calendars, and weather appear automatically.

For extra features, see the full guide in **[`home-assistant/README.md`](home-assistant/README.md)**:

| Extra | What it enables | Where to find it |
| --- | --- | --- |
| **Helper YAML package** | Optional TTS broadcast script, smart-plug appliance tracking, and AC auto-off timer pattern | [`home-assistant/packages/house_console_helpers.yaml`](home-assistant/packages/house_console_helpers.yaml) |
| **Entity Config JSON** | Solar / battery / grid energy flow, EVs, pool heater, washer/dryer, custom AQI & doorbell entities | [Sample JSON in `home-assistant/README.md`](home-assistant/README.md#4-optional-integrations-energy-ev-pool-appliances) |
| **Household Config Sync** | Share home name & entity mapping across every tablet/phone without syncing personal tokens | [Sync instructions](home-assistant/README.md#5-auto-syncing-config-across-household-devices) |
| **Zero-Battery Doorbell Push** | Wake a locked phone straight into live doorbell video via self-hosted `ntfy` / UnifiedPush (no Firebase keys) | [Push instructions](home-assistant/README.md#6-lock-screen-doorbell-calls-zero-battery-push-via-unifiedpush--ntfy) |

<p align="center"><img src="docs/brand/divider.svg" width="100%" height="6" alt="" /></p>

## Screenshots

> Captured against a synthetic demo household (*Oakridge House*) — no personal data or real devices.

<details>
<summary><strong>Tablet — Light &amp; Dark (1280 × 800dp)</strong></summary>

| Light Mode | Dark Mode |
| :---: | :---: |
| ![Tablet Home Overview Light](docs/screenshots/tablet-overview.png)<br>*Overview* | ![Tablet Home Overview Dark](docs/screenshots/tablet-overview-dark.png)<br>*Overview* |
| ![Tablet Doorbell Live Video Call Light](docs/screenshots/tablet-doorbell.png)<br>*Doorbell Live Video Call* | ![Tablet Doorbell Live Video Call Dark](docs/screenshots/tablet-doorbell-dark.png)<br>*Doorbell Live Video Call* |
| ![Tablet Spatial Data Lenses Light](docs/screenshots/tablet-lenses.png)<br>*Spatial Lenses — Thermal &amp; Mould* | ![Tablet Spatial Data Lenses Dark](docs/screenshots/tablet-lenses-dark.png)<br>*Spatial Lenses — Live Power* |
| ![Tablet 2D Spatial Floorplan Light](docs/screenshots/tablet-floorplan.png)<br>*2D Floorplan &amp; Live Sensors* | ![Tablet 2D Spatial Floorplan Dark](docs/screenshots/tablet-floorplan-dark.png)<br>*2D Floorplan &amp; Live Sensors* |
| ![Tablet Flows Light](docs/screenshots/tablet-flows.png)<br>*Flows &amp; Ghost Automations* | ![Tablet Flows Dark](docs/screenshots/tablet-flows-dark.png)<br>*Flows &amp; Ghost Automations* |
| ![Tablet Settings Light](docs/screenshots/tablet-settings.png)<br>*Searchable Settings* | ![Tablet Settings Dark](docs/screenshots/tablet-settings-dark.png)<br>*Searchable Settings* |
| ![Tablet Household & Living Modes Light](docs/screenshots/tablet-living.png)<br>*Living Modes* | ![Tablet Household & Living Modes Dark](docs/screenshots/tablet-living-dark.png)<br>*Living Modes* |
| ![Tablet Family Locator Light](docs/screenshots/tablet-family.png)<br>*Family Locator* | ![Tablet Family Locator Dark](docs/screenshots/tablet-family-dark.png)<br>*Family Locator* |
| ![Tablet Network Light](docs/screenshots/tablet-network.png)<br>*Network Telemetry* | ![Tablet Network Dark](docs/screenshots/tablet-network-dark.png)<br>*Network Telemetry* |
| ![Tablet Energy Light](docs/screenshots/tablet-energy.png)<br>*Energy &amp; Solar* | ![Tablet Energy Dark](docs/screenshots/tablet-energy-dark.png)<br>*Energy &amp; Solar* |
| ![Tablet Cars Light](docs/screenshots/tablet-cars.png)<br>*EV &amp; Charging* | ![Tablet Cars Dark](docs/screenshots/tablet-cars-dark.png)<br>*EV &amp; Charging* |
| ![Tablet Weather Light](docs/screenshots/tablet-weather.png)<br>*Weather* | ![Tablet Weather Dark](docs/screenshots/tablet-weather-dark.png)<br>*Weather* |
| ![Tablet Climate Light](docs/screenshots/tablet-climate.png)<br>*Climate Intelligence* | ![Tablet Climate Dark](docs/screenshots/tablet-climate-dark.png)<br>*Climate Intelligence* |
| ![Tablet Lights Light](docs/screenshots/tablet-lights.png)<br>*Lights* | ![Tablet Lights Dark](docs/screenshots/tablet-lights-dark.png)<br>*Lights* |
| ![Tablet Media &amp; TV Rooms Light](docs/screenshots/tablet-media.png)<br>*Media &amp; TV Rooms* | ![Tablet Media &amp; TV Rooms Dark](docs/screenshots/tablet-media-dark.png)<br>*Media &amp; TV Rooms* |
| ![Tablet Gesture Pads Light](docs/screenshots/tablet-lights-gestures.png)<br>*Gesture Lighting Pads* | ![Tablet Gesture Pads Dark](docs/screenshots/tablet-lights-gestures-dark.png)<br>*Gesture Lighting Pads* |

</details>

<details>
<summary><strong>Ambient Mode Stills (6 Modes)</strong></summary>

| | |
| :---: | :---: |
| ![Ambient Clock](docs/screenshots/ambient-clock.png)<br>*Classic Clock* | ![Ambient Energy Flow](docs/screenshots/ambient-energy.png)<br>*Live Energy Flow* |
| ![Ambient Night Sky](docs/screenshots/ambient-night-sky.png)<br>*Astronomical Night Sky* | ![Ambient Weather Mood](docs/screenshots/ambient-weather.png)<br>*Weather Mood* |
| ![Ambient Now Playing](docs/screenshots/ambient-now-playing.png)<br>*Now Playing* | ![Ambient Photo Frame](docs/screenshots/ambient-photos.png)<br>*Ken Burns Photo Frame* |

</details>

<details>
<summary><strong>Google TV &amp; Android TV Stills (1080p)</strong></summary>

| | |
| :---: | :---: |
| ![Google TV Home Dashboard](docs/screenshots/tv-home.png)<br>*Home Dashboard* | ![Google TV Security Cameras](docs/screenshots/tv-cameras.png)<br>*Camera Wall* |
| ![Google TV Energy and EV](docs/screenshots/tv-energy.png)<br>*Energy &amp; EV Flow* | ![Google TV Rooms and Lights](docs/screenshots/tv-rooms.png)<br>*Rooms &amp; Lights* |
| ![Google TV Climate and Weather](docs/screenshots/tv-climate.png)<br>*Weather &amp; Climate* | ![Google TV QR Pairing](docs/screenshots/tv-setup-qr.png)<br>*QR Phone Pairing* |

</details>

<details>
<summary><strong>Phone — Light Mode</strong></summary>

| Overview | Doorbell Call | Spatial Lenses | Family Locator |
| :---: | :---: | :---: | :---: |
| ![Mobile Overview Light](docs/screenshots/mobile-overview.png) | ![Mobile Doorbell Light](docs/screenshots/mobile-doorbell.png) | ![Mobile Spatial Lenses Light](docs/screenshots/mobile-lenses.png) | ![Mobile Family Light](docs/screenshots/mobile-family.png) |

| Climate | Lights | Energy &amp; Battery | Network |
| :---: | :---: | :---: | :---: |
| ![Mobile Climate Light](docs/screenshots/mobile-climate.png) | ![Mobile Lights Light](docs/screenshots/mobile-lights.png) | ![Mobile Energy Light](docs/screenshots/mobile-energy.png) | ![Mobile Network Light](docs/screenshots/mobile-network.png) |

| EV &amp; Charging | Gesture Pads | Weather | 2D Floorplan |
| :---: | :---: | :---: | :---: |
| ![Mobile Cars Light](docs/screenshots/mobile-cars.png) | ![Mobile Gesture Pads Light](docs/screenshots/mobile-lights-gestures.png) | ![Mobile Weather Light](docs/screenshots/mobile-weather.png) | ![Mobile 2D Floorplan Light](docs/screenshots/mobile-floorplan.png) |

| Flows | Living Modes | Settings | Energy Watch (Phone) |
| :---: | :---: | :---: | :---: |
| ![Mobile Flows Light](docs/screenshots/mobile-flows.png) | ![Mobile Living Modes Light](docs/screenshots/mobile-living.png) | ![Mobile Settings Light](docs/screenshots/mobile-settings.png) | ![Mobile Energy Watch](docs/screenshots/mobile-energy-watch.png) |

| Home Today Settings | On-Device AI &amp; Firewall Settings |
| :---: | :---: |
| ![Mobile Home Today Settings](docs/screenshots/mobile-settings-home-today-light.png) | ![Mobile AI Settings](docs/screenshots/mobile-settings-ai-light.png) |

| BLE Occupancy Fusion &amp; Follow-Me Audio | Portable Backup &amp; HA Repairs |
| :---: | :---: |
| ![Mobile BLE Occupancy Fusion Settings](docs/screenshots/mobile-settings-kiosk-latter-light.png) | ![Mobile Portable Backup &amp; Repairs Settings](docs/screenshots/mobile-settings-rooms-light.png) |

| Media &amp; Unified TV Rooms | TV Remote Sheet | Sample Home Preview | Appearance, Motion &amp; Developer Gate |
| :---: | :---: | :---: | :---: |
| ![Mobile Media &amp; TV Rooms](docs/screenshots/mobile-media.png) | ![Mobile TV Remote Sheet](docs/screenshots/mobile-tv-remote.png) | ![Mobile Sample Home Preview](docs/screenshots/mobile-sample-home.png) | ![Mobile Appearance &amp; Motion Level](docs/screenshots/mobile-settings-appearance-light.png) |

</details>

<details>
<summary><strong>Energy Watch &amp; Schedule Studio Highlights</strong></summary>

| Tablet Energy Watch &amp; Spot Pricing | Tablet Flows &amp; Schedule Studio |
| :---: | :---: |
| ![Tablet Energy Watch](docs/screenshots/tablet-energy-watch.png) | ![Tablet Schedule Studio](docs/screenshots/tablet-flows.png) |

</details>

<details>
<summary><strong>Climate 24h History &amp; Performance</strong></summary>

| Light Mode | Dark Mode |
| :---: | :---: |
| ![Mobile Climate 24h History Light](docs/screenshots/mobile-climate-detail.png) | ![Mobile Climate 24h History Dark](docs/screenshots/mobile-climate-detail-dark.png) |

</details>

<details>
<summary><strong>Phone — Dark Mode</strong></summary>

| Overview | Doorbell Call | Spatial Lenses | Family Locator |
| :---: | :---: | :---: | :---: |
| ![Mobile Overview Dark](docs/screenshots/mobile-overview-dark.png) | ![Mobile Doorbell Dark](docs/screenshots/mobile-doorbell-dark.png) | ![Mobile Spatial Lenses Dark](docs/screenshots/mobile-lenses-dark.png) | ![Mobile Family Dark](docs/screenshots/mobile-family-dark.png) |

| Climate | Lights | Energy &amp; Battery | Network |
| :---: | :---: | :---: | :---: |
| ![Mobile Climate Dark](docs/screenshots/mobile-climate-dark.png) | ![Mobile Lights Dark](docs/screenshots/mobile-lights-dark.png) | ![Mobile Energy Dark](docs/screenshots/mobile-energy-dark.png) | ![Mobile Network Dark](docs/screenshots/mobile-network-dark.png) |

| EV &amp; Charging | Gesture Pads | Weather | 2D Floorplan |
| :---: | :---: | :---: | :---: |
| ![Mobile Cars Dark](docs/screenshots/mobile-cars-dark.png) | ![Mobile Gesture Pads Dark](docs/screenshots/mobile-lights-gestures-dark.png) | ![Mobile Weather Dark](docs/screenshots/mobile-weather-dark.png) | ![Mobile 2D Floorplan Dark](docs/screenshots/mobile-floorplan-dark.png) |

| Flows | Living Modes | Media &amp; TV | Settings |
| :---: | :---: | :---: | :---: |
| ![Mobile Flows Dark](docs/screenshots/mobile-flows-dark.png) | ![Mobile Living Modes Dark](docs/screenshots/mobile-living-dark.png) | ![Mobile Media Dark](docs/screenshots/mobile-media-dark.png) | ![Mobile Settings Dark](docs/screenshots/mobile-settings-dark.png) |

</details>

<details>
<summary><strong>Wear OS Stills (Round OLED)</strong></summary>

| Home Hub | Live Energy | EV &amp; Charging | Climate Dial |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/wear-home.png" width="160" alt="Wear OS Home Quick Hub" /> | <img src="docs/screenshots/wear-energy.png" width="160" alt="Wear OS Live Energy Glance" /> | <img src="docs/screenshots/wear-ev.png" width="160" alt="Wear OS EV Controls" /> | <img src="docs/screenshots/wear-climate.png" width="160" alt="Wear OS Rotary Climate Dial" /> |

| Room Lights &amp; Dimmer | Rooms &amp; Lights | Security | Family &amp; Voice |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/wear-dimmer.png" width="160" alt="Wear OS Room Lights and Dimmer" /> | <img src="docs/screenshots/wear-rooms.png" width="160" alt="Wear OS Rooms and Lights" /> | <img src="docs/screenshots/wear-security.png" width="160" alt="Wear OS Security and Hold-to-Confirm" /> | <img src="docs/screenshots/wear-family.png" width="160" alt="Wear OS Family and Voice Assist" /> |

</details>

---

## License

Released under the [PolyForm Noncommercial License 1.0.0](LICENSE). Personal and noncommercial use is permitted; commercial use requires a separate license.
