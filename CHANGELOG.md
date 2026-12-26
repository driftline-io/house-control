# Changelog

All notable public releases of **House Control** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

---

## [0.19.0] - 2026-12-27

### Added
- **CI Guardrails & Secret Scanning**: Ratcheting Kotlin file-size gate (`tools/check_file_size.py` + baseline, new-file cap `600`), `.gitleaks.toml` + `tools/check_secrets.py` in Android and iOS CI, and strict non-registry reachability checks in `tools/check_module_reachability.py`.
- **Sign-Out Scope Manifest & Account-Switch Guard**: Full manifest-driven `SignOutSweeper` covering all 27 `SharedPreferences` files and cache directories plus `AccountSwitchGuard` home/user fingerprinting.
- **Tablet Reliability Pack**: Battery temperature HA sensor publishing with `ReconnectBackoff`, `SilencedCaptureWatch` zero-PCM microphone detection, and `WakeRedrawWatchdog`.
- **Motion `Still` Tier & Scheduled Theme/Dim**: In-app `Full / Reduced / Still` motion selector, scheduled night Dim window, and scheduled Light/Dark Auto override (`ThemeSchedulePolicy`).
- **Voice UX, Multi-Tablet Lease & Audio Sync**: Quick Voice & AI Preset (`Simple` / `Local` / `Custom`), wake-word ack beep (`VoiceAckCue`), `CapabilityLeaseArbiter`, `SharedAudioBuffer`, NTP-style `ClockDriftFilter`, and ref-counted `VoiceDuckController`.
- **NVR / Frigate Clip Playback UX**: `NvrClipEvent`, `NvrTimelineMath`, LAN/HTTPS-validated `FrigateApiParser`, and `CameraClipReviewStrip` (Live toggle, day bar, 24h scrubber, clip strip; defaults to live + muted).

### Changed
- Gated all remaining `AmbientScreen` loops on `LocalReducedMotion`; fixed phone-landscape Energy node clipping, Now Playing pill overlap, `RuntimeCapabilitiesCard` label wrapping, and `LowBatteryWatchPolicy` solar/inverter sensor false positives.

### Security
- Stripped `remoteAdmin.apiToken` from `sanitizedForSharedSync()`, added Keystore-backed `RemoteAdminSecretStore`, RFC1918 subnet enforcement (`403`), rate limiting/lockout (`429`), `NonceLedger` replay protection (`409`), `FleetProfilePolicy` allowlist clamps, and token-free `RemoteAdminAuditLog`.

---

## [0.18.0] - 2026-12-27

### Added
- **Security Readiness, Bin Collection & Low-Battery Watch**: "Is Everything Closed?" readiness report with open durations, detector grouping, Alarmo check, exclusions, shutter toggle, 24h/7d timeline filter, color-coded bin countdowns, and low-battery sensor scanning.
- **Home Today, Actionable Alerts, Energy Insights & Presence Routines**: Unified **Home Today** surface with **Actionable Alert Center** (Quiet-Hours-aware), **Energy & Mystery Load** room breakdown, **Presence Routine** prompts, **Glance Priority**, in-app **Auto-Discovery**, and live **Runtime Capabilities** diagnostics.
- **Architecture, CI & Test Harness**: Extracted `ConsoleNavController`, `SettingsCategoryCatalog`, and `AmbientLayoutCalculator`; added `FakeHaHarnessTest`, Kover `minBound(15)` CI gate, `check_module_reachability.py` (`15/15` wired), reusable HTTP 429 retry action, expanded `shared-contracts/` fixtures, and Linux `swift:6.0` CI for `HouseCore`.

### Changed
- **Settings IA, Plain-Language UX & Motion Pass**: Split **Doorbell & Intercom** out of **Rooms & Sync**, added **Quiet for 2 hours** preset and collapsible **Advanced setup**, migrated new cards to `WcTokens`, `Motion.EaseSheet`/`SpringColor`/`SpringSettle`, `LocalReducedMotion`, swipe-to-dismiss, `tnum`, and replaced deprecated `LocalClipboardManager` calls.

### Security
- Fail-closed Remote Admin auth (`/api/*` incl. `/api/status`), safe JSON/HTML escaping, keyguard unlock required on every doorbell opener relay, runtime `RECORD_AUDIO` gate, canonical path-traversal guard + TTL purge for visitor snapshots, and strict LAN host validation for WebRTC `localOnly` mode.

---

## [0.17.0] - 2026-12-26

### Added
- **Intercom, Sound Monitor, Doorbell & Family Chat**:
  - On-device RAM-only baby/pet/smoke Sound Monitor with Goertzel 3.15 kHz smoke-alarm detection and synthesized sleep sounds (`white_noise`, `rain`, `heartbeat`).
  - Scheduled Quiet Hours with overnight wrap-around windows, day-of-week filtering, and silent visual-only doorbell/intercom alerts.
  - Ring-All LAN intercom signaling with automatic cancel of other ringing stations on first accept/hangup.
  - Doorbell visitor snapshots (bounded local store) and 1-tap door/gate opener action on the lock-screen doorbell call UI (keyguard-protected for locks/covers).
  - Local broadcast / parcel alert banners (`house_console_broadcast`) with TTL expiry and deduplication.
  - Local HA Whisper STT voice message transcription (`haOnly = true` by default) and rich family chat actions (reactions, replies, edits, soft-delete tombstones, pinning, forwarding, and To-Do creation).
  - Local-only STUN/TURN call privacy settings and unified Settings card (`IntercomAndMonitorSettingsCard`).
- **Home Maintenance Log & Front Door Visits**:
  - Recurring household upkeep log (`UpkeepTask`) with due-soon/overdue sorting, starter checklist, and 1-tap completion.
  - Chronological Front Door Visits timeline combining snapshots with delivery/visitor/vehicle classification and filters.
- **Room Presence Consensus & Location Enrichment**:
  - Multi-station RSSI quorum voting with doorway hysteresis, dwell holds, Grid-EYE/Omron D6T thermal occupancy support, and `room-assistant`-compatible HA entity/MQTT payloads.
  - Reverse-geocoded place labels, Haversine distance & approaching/leaving direction from home, GPS jitter filtering (`min 10 m`), and 1-tap Google/Apple/OSM map links.
- **Kiosk, Fleet, Power Modeling & Onboarding Tools**:
  - Remote Web Setup/Admin HTTP router (`port 2324`) and latest-wins fleet profile sync with bearer-token authentication.
  - Alarms & multi-timers with snooze and ambient summary; wake-word Voice Satellite state machine & identity profile matching; compass edge-swipe navigation; smart-plug 20–80% battery charge limiter; and ambient CPU/GPU pause optimizations.
  - Dynamic virtual power estimation (`fixed`, `light_linear`, `fan_linear`, `media_player`), standby/vampire load tracking, room/category rollups, unaccounted load delta, and daily/monthly cost badges.
  - `tools/discover_and_validate.py` Home Assistant auto-discover & config validator CLI, auto-hiding empty optional modules, and 9-language core string table (`en`, `fr`, `es`, `de`, `it`, `pl`, `ru`, `zh`, `ja`).

### Fixed
- **Settings Navigation Stack**: Lifted `settingsCategory` into `MainActivity` so system Back and the top-bar back arrow pop cleanly from a section back to the Settings hub (clearing active search first), with section titles and a highlighted **`← Settings`** chip.
- **Ambient Mode Phone Landscape**: Added a compact-landscape (`h < 500 dp`) hero metrics branch, `.clipToBounds()` on the energy stage, and height-aware node scaling so orbital circles no longer overlap the date or headline.
- **Manifest Wear Sync Service**: Fixed `MissingClass` lint error by using the full `com.houseconsole.wear.WearSyncListenerService` class name.

---

## [0.16.0] - 2026-12-23

Initial public release of **House Control** for Home Assistant (PolyForm Noncommercial License 1.0.0).

### Highlights
- **Cross-Platform Apps**: Native Android phone & wall-tablet console (Jetpack Compose), Google TV / Android TV 10-foot living-room app (`tv/`), standalone Wear OS watch app with Tiles & Complications (`wear/`), Android Auto, plus native Swift 6 / SwiftUI apps for iOS, iPadOS, Apple Watch, CarPlay, and Widgets (`ios/`).
- **Zero-YAML Setup & Discovery**: First-run Setup Wizard (Long-Lived Access Token or OAuth2) with automatic discovery for floors, rooms, lights, climate, covers, cameras, media, weather, calendars, people, EVs, and network hardware.
- **2D Spatial Floorplans & Lighting**: Multi-floor interactive 2D floorplans (*Rooms*, *Thermal*, *Power*, *Presence*, *Wi-Fi* heatmaps + 24h replay), whole-home dimmer, expandable room controls, Gesture Lighting Pads with soft fades, circadian warmth curve, and photo-to-room mood painter.
- **Energy, Climate & EV Intelligence**: Live Solar / Battery / Grid / Home / EV flows, 24h Energy Autopilot with savings tracking and *Why?* explanations, appliance watchdog, North America & metric/imperial unit/tariff support, AC auto-off countdown timers, timed climate overrides, and Mould & Condensation Watch.
- **Security, Doorbell & Household Living**: Live doorbell video call with 2-way talk and quick replies, multi-camera wall & theater, Hold-to-Confirm safety rings, built-in Family Locator, family chat & intercom broadcasts, Kitchen Fridge Board, House Runway leaving prep, Life-Event Modes, Scoped Guest Passes, and per-user access control.
- **Wall Tablet, Ambient & Local AI**: Burn-in shift, kiosk mode, front-camera motion/face wake, offline alarms, optional LAN audio sync & peer kiosk calls, 6 morphing Ambient screensavers (plus Google TV live lyrics & Photo Frame), natural rule builder, Ghost Automations, and opt-in local MCP AI Gateway.
- **Unified Motion & OLED Polish**: Shared cross-platform motion tokens, live reduced-motion support, one-shot pre-blurred artwork pipeline with paused-state animation gating, dynamic cover-art glow & kinetic synced lyrics, true `#000000` OLED Wear OS / watchOS canvases, and tabular numerals across live clocks and gauges.
- **Privacy & Security**: Hardware-backed credential storage (Android Keystore AES-GCM / iOS Keychain), strict origin checks, HTTPS enforcement for remote URLs, PBKDF2 PIN hashing with lockout backoff, SHA-256 verified downloads, backup exclusion, household wipe on sign-out, and strictly opt-in redacted diagnostics.
