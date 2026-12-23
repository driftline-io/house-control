# Changelog

All notable public releases of **House Console** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

---

## [0.16.0] - 2026-12-23

Initial public release of **House Console** for Home Assistant (PolyForm Noncommercial License 1.0.0).

### Highlights
- **Cross-Platform Apps**: Native Android phone & wall-tablet console (Jetpack Compose), Google TV / Android TV 10-foot living-room app (`tv/`), standalone Wear OS watch app with Tiles & Complications (`wear/`), Android Auto, plus native Swift 6 / SwiftUI apps for iOS, iPadOS, Apple Watch, CarPlay, and Widgets (`ios/`).
- **Zero-YAML Setup & Discovery**: First-run Setup Wizard (Long-Lived Access Token or OAuth2) with automatic discovery for floors, rooms, lights, climate, covers, cameras, media, weather, calendars, people, EVs, and network hardware.
- **2D Spatial Floorplans & Lighting**: Multi-floor interactive 2D floorplans (*Rooms*, *Thermal*, *Power*, *Presence*, *Wi-Fi* heatmaps + 24h replay), whole-home dimmer, expandable room controls, Gesture Lighting Pads with soft fades, circadian warmth curve, and photo-to-room mood painter.
- **Energy, Climate & EV Intelligence**: Live Solar / Battery / Grid / Home / EV flows, 24h Energy Autopilot with savings tracking and *Why?* explanations, appliance watchdog, North America & metric/imperial unit/tariff support, AC auto-off countdown timers, timed climate overrides, and Mould & Condensation Watch.
- **Security, Doorbell & Household Living**: Live doorbell video call with 2-way talk and quick replies, multi-camera wall & theater, Hold-to-Confirm safety rings, built-in Family Locator, family chat & intercom broadcasts, Kitchen Fridge Board, House Runway leaving prep, Life-Event Modes, Scoped Guest Passes, and per-user access control.
- **Wall Tablet, Ambient & Local AI**: Burn-in shift, kiosk mode, front-camera motion/face wake, offline alarms, optional LAN audio sync & peer kiosk calls, 6 morphing Ambient screensavers (plus Google TV live lyrics & Photo Frame), natural rule builder, Ghost Automations, and opt-in local MCP AI Gateway.
- **Unified Motion & OLED Polish**: Shared cross-platform motion tokens, live reduced-motion support, one-shot pre-blurred artwork pipeline with paused-state animation gating, dynamic cover-art glow & kinetic synced lyrics, true `#000000` OLED Wear OS / watchOS canvases, and tabular numerals across live clocks and gauges.
- **Privacy & Security**: Hardware-backed credential storage (Android Keystore AES-GCM / iOS Keychain), strict origin checks, HTTPS enforcement for remote URLs, PBKDF2 PIN hashing with lockout backoff, SHA-256 verified downloads, backup exclusion, household wipe on sign-out, and strictly opt-in redacted diagnostics.
