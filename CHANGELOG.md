# Changelog

All notable public releases of **House Control** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

---

## [0.29.0] - 2026-12-30

### Added & Changed
- **Release Infrastructure & Security Hardening (Wave 0)**: Single `VERSION` source of truth synced across Android, Home Assistant (`manifest.json`), and iOS (`project.yml`); unified 10-gate `tools/preflight.py`, polyglot `tools/check_file_size.py` (`<= 600` LOC new-file cap + ratcheted baseline), `tools/check_media_hygiene.py`, sharded CI workflows, HA Brain `websocket_api.py` decomposition (`ws_*.py`, `state_tx.py`, `rbac.py`, `push_security.py`, `store_backup.py`, `alert_presets.py`), pairing/RBAC/Magic Pass hardening, and ABI-scoped release NDK filters (`82M → 51M` on Kiosk & Phone APKs).
- **Onboarding, Tactile Sheets, Truthfulness & HA Brain Sync (Wave 1)**: Two-Door Step 0 Setup Wizard, unified 3-tab `"Invite to Home"` dialog (*QR Device | LAN Transfer | Magic Pass*), deep-linked `FirstWeekChecklistCard` below People & Glance, `MagneticDeadboltThrowControl` & `DirectPullSlattedBlind` fixes, `ClimateSheet` header Power toggle, truthful Energy MPC (`"Estimated"` badge + synced tariffs), hub-synced `home_dossier` & `floorplan_meta` (`ws_dossier_floorplan.py`), `FLAG_SECURE` 2-of-3 Household Recovery Keys with `Restore from 2`, unit-aware Magic Pass steppers & real `"Share Pass"` intent, iOS Alert Calls / QR Pairing / Magic Pass / Memory parity, cleaned `AmbientModeView.swift` (`-215` LOC), pin-first SPKI TLS auto-migration + iOS Keychain `TlsPinStore` & `SignOutScopeManifest`, Compose stability config, and `profileinstaller` Baseline Profile.
- **Overview Packing, Easy Read, Non-EV Garage, Auto-Tuck, `STILL` & Crypto Polish (Wave 2)**: 2-column tablet/iPad Overview packing, unbundled Overview cards, `Glance | Tuning` toggle, collapsed `"Advanced Keys & YAML"`, `"Something's Not Working"` & offline `"Emergency Manual"` sheets, pinned tablet rail `Edit` footer & overflow badge sum, `"Easy Read"` rename with `1.2s` hold-off buttons and live Locks/Blinds/Presence section, ICE/PHEV `Fuel & Garage` view, `SpaceVisibilityPolicy` auto-tuck, full `MotionLevel.STILL` compliance with 3rd `"Still Motion"` preview pill, `ApproachBloomBar` & `TouchOriginWakeBloomView` animation fixes, per-home `lan_intercom_psk` & `push_e2e_key`, `IntercomReplayGuard`, `PBKDF2WithHmacSHA256` Privacy Shield PIN hashing, timeout-bounded `blockingTokenForOkHttp()`, and `MainConsoleActionsFactory` extraction.

### Fixed
- **Account Switch Guard Upgrade & Home-Rename Wipe (`SignOutScopeManifest.kt`, `MainActivity.kt`, `Wave1Wave2FeatureTests.kt`)**: Removed mutable `homeName` from `AccountSwitchGuard.stableHomeKey`, added `legacyCandidateUrls` migration so `v0.28.2` single-URL fingerprints upgrade silently without wiping tokens, and switched `checkAndSweepOnSwitch` to `sweepForHomeSwitch(...)` so tokens and TLS pins survive legitimate home/user switches.

### Documentation & Release Builds
- **Refreshed Screenshots & Walkthroughs (`docs/screenshots/`)**: Re-captured 13 synthetic *Oakridge House* light/dark stills (`mobile-overview*`, `mobile-energy*`, `mobile-settings*`, `mobile-settings-appearance-light`, `tablet-overview*`, `tablet-energy*`, `tablet-settings*`) and rebuilt 24 fps `demo-tablet.{mp4,gif}` (`381 KB` MP4) and `demo-phone.{mp4,gif}` (`402 KB` MP4).
- **Signed Release APKs (`release.sh --all`, `versionCode 523395`)**: Wall Tablet Kiosk (`house.apk`, `0.29.0.523395`, `51M`), Phone (`house-phone.apk`, `0.29.0.523395-phone`, `51M`), Wear OS (`house-wear.apk`, `0.29.0.523395-wear`, `3.9M`), Google TV (`house-tv.apk`, `0.29.0.523395-tv`, `3.1M`), and Kiosk Launcher (`house-launcher.apk`, `1.0.523395`, `66K`).

## [0.28.2] - 2026-12-30

### Changed
- **Dedicated Vehicles (`Cars`) Space** (`SpaceMigration.kt`, `SpaceMigration.swift`, `core_contracts.json`, `Shell.kt`, `MenuOrder.kt`, `MainSystemsSpaceHosts.kt`, `MainActivity.kt`, `Theme.swift`, `AppState.swift`, `RootView.swift`):
  - Promoted Vehicles out of **Energy** into its own top-level 8-Space menu item (`Tab.Cars("Vehicles", "car", "Vehicles")` on Android using the generic `"car"` icon, `ConsoleTab.cars` `"car.fill"` on iOS) so non-EV and EV vehicles are independently reorderable, pinnable, and hideable without affecting Energy.
  - Split `EnergySpaceHost` and `CarsSpaceHost` (`MainSystemsSpaceHosts.kt`, `MainActivity.kt`) and removed the `energySubView` pill wrapper on both Android and iOS (`RootView.swift`, `AppState.swift`).
  - Added a pre-upgrade `schemaVersion = 2` RBAC compatibility bridge preserving `allowedTabs = ["Energy"]` policies whose `allowedSubViews` include `"cars"` in both Kotlin and Swift, updated `shared-contracts/fixtures/core_contracts.json` (`Cars -> expectedSpace: "Cars"`), and expanded unit coverage (`RoleAccessControlTest.kt`, `MenuOrderAndAmbientTest.kt`, `UserAccessControlTest.kt`, `HaSocketAndAuthTests.swift`).

### Documentation & Release Builds
- **Refreshed Screenshots & Walkthroughs (`docs/screenshots/`)**: Re-captured 12 synthetic *Oakridge House* light/dark stills (`mobile-energy*`, `mobile-cars*`, `tablet-energy*`, `tablet-cars*`, `tablet-climate*`, `tablet-floorplan*`) showing the clean single-view Energy screen, dedicated Vehicles screen (using the studio white Model Y charging render), and 8-Space tablet rail; rebuilt smooth 24 fps `demo-tablet.{mp4,gif}` (`367 KB` MP4) and `demo-phone.{mp4,gif}` (`417 KB` MP4) and updated `README.md`.
- **Signed Release APKs (`release.sh`, `versionCode 522864`)**: Published verified signed APKs & OTA manifests for Wall Tablet Kiosk (`house.apk`, `0.28.522864`, `82M`), Phone (`house-phone.apk`, `0.28.522864-phone`, `82M`), Google TV (`house-tv.apk`, `0.28.522864-tv`, `3.1M`), Wear OS (`house-wear.apk`, `0.28.522864-wear`, `3.9M`), and Kiosk Launcher (`house-launcher.apk`, `1.0.522864`, `68K`).

## [0.28.1] - 2026-12-30

### Added & Hardened
- **Coordinated Alert Calls, Parallel HLS Pre-Warming & Single-Screen Critical Alerts** (`alert_calls.py`, `services.yaml`, `CoreAlertCallsAndPairing.kt`, `AlertCallsAndPairing.swift`, `HaAlertCallClient.kt`, `AlertCallScreenUi.kt`, `DoorbellCallActivity.kt`, `DoorbellCallSupport.kt`, `DoorbellPush.kt`, `AlertCallsAndPairingUi.kt`):
  - Warms Home Assistant camera HLS streams in parallel on alert start and fetches snapshots asynchronously without delaying ring delivery.
  - Tracks atomic first-to-answer state (`ringing → answered | declined | missed | cancelled | ended`), cancelling other phones with `"Answered by <name>"`, supporting timeout escalation and broadcast hazard confirm mode.
  - Adds `house_control.trigger_alert_call` / `cancel_alert_call` services and 6 native presets (*Doorbell*, *Gate Entry*, *Intrusion Alert*, *Water Leak*, *Fire / Gas Hazard*, *Delivery*) with single-screen Confirm/Decline, live active-entity chips, Speaker/Earpiece audio routing, and RBAC-enforced declared-action allowlists blocking system/shell domains.
- **One-Time 10-Minute Admin QR Device Pairing & Token Revocation** (`device_pairing.py`, `POST /api/house_control/pair`, `QrDevicePairingAdminCard`, `QuickQrPairIntakeDialog`, `AndroidManifest.xml`, `MainActivity.kt`, `PartDInteractionsUi.kt`, `SetupWizardHelpers.kt`):
  - Issues single-use 10-minute pairing QRs (`housecontrol://pair?url=...&code=...`) that exchange once (IP rate-limited) for a dedicated revocable Home Assistant long-lived access token, sweeps orphaned tokens after 10 minutes, and deletes the HA refresh token immediately on 1-tap device revoke.
- **Opt-In Alert Latency & Doze Diagnostics** (`AlertCallLatencyTracer.kt`, `house_control/time`, `AlertCallsPresetAndDiagnosticsCard`, `SignOutScopeManifest.kt`, `IntercomAndMonitorSettingsCard.kt`):
  - Anchors monotonic phone marks (`received → notified → opened → screen → loaded`) to HA's clock via an NTP-style midpoint sync alongside Doze, standby bucket, network transport, and `canUseFullScreenIntent` diagnostics.
- **Contracts & Parity Sync**: Added `"alert_calls"` to `TRACKED_SECTIONS` and `"alert_calls"`, `"qr_device_pairing"`, `"alert_latency_trace"` to `capabilities` across HA Python, `:core-ha`, Swift 6 `HouseCore`, and `shared-contracts`.

### Fixed & Polished
- **Live Readability Preview (`TactileCraftPolishUi.kt`)**: Placed `"LIVE READABILITY PREVIEW"` on its own top line above a `FlowRow` of uniform single-line `"Night Dim"` and `"1.3× Text"` pills, adapted dark-preview pill contrast, keyed `previewDim` on `appConfig.dimScheduleEnabled`, and scaled `lineHeight` alongside `fontSize`.
- **Unified Climate Auto-Off (`Climate.kt`)**: Removed the duplicate `"HA AUTO-OFF TIMER"` picker when `onStartOverride` is available, added a unified `"Custom auto-off…"` (`15m–120m`) picker inside `QUICK BOOST & AUTO-OFF`, and retained only an `"HA AUTO-OFF TIMER ACTIVE"` status/cancel banner if an external HA automation starts a legacy `timer.*`.
- **Lint & SDK Hygiene (`AlertCallLatencyTracer.kt`, `AlertCallScreenUi.kt`)**: Removed redundant `SDK_INT >= P` guard (`minSdk = 28`) and unused trailing `Unit` (`:app:lintPhoneStoreDebug` reports `0` new issues, `7` baselined).

### Documentation & Release Builds
- **Refreshed Screenshots (`docs/screenshots/`)**: Re-captured synthetic *Oakridge House* `mobile-settings-appearance-light.png` and added `mobile-settings-intercom-light.png`.
- **Signed Release APKs (`release.sh`, `versionCode 522794`)**: Aligned module release versions to `0.28.<vc>` (`app/tv/wear/release.sh`) and published signed APKs & OTA manifests for Wall Tablet Kiosk (`house.apk`, `0.28.522794`, `82M`), Phone (`house-phone.apk`, `0.28.522794-phone`, `82M`), Google TV (`house-tv.apk`, `0.28.522794-tv`, `3.1M`), Wear OS (`house-wear.apk`, `0.28.522794-wear`, `3.9M`), and Kiosk Launcher (`house-launcher.apk`, `1.0.522794`, `66K`).

## [0.28.0] - 2026-12-30

### Added & Hardened
- **Trust, Security & Polish Foundation**:
  - **iOS TLS Pinning (`Transport.swift`, `AppState.swift`)**: Real `SecTrust` SPKI SHA-256 certificate pinning delegate with fail-closed mismatch rejection.
  - **Multi-Home Keyring & Encrypted LAN Peer Intercom (`SignOutScopeManifest.kt`, `MainActivityActions.kt`, `CoreLanAuthAndPairing.kt`, `HouseApp.kt`, `LanPeerIntercomManager.kt`)**: Preserves per-home tokens, TLS pins, and encryption keys across `sweepForHomeSwitch` (`sweep()` still wipes 100%); provisions `lan_intercom_psk` and encrypts `/peer/frame` payloads with AES-256-GCM, rejecting cleartext frames.
  - **Fail-Closed Local MCP & HA Brain Hardening (`LocalMcpServer.kt`, `ledger.py`, `store.py`, `websocket_api.py`, `__init__.py`)**: Fails closed on `LocalMcpGateway.isWriteEntityAllowed`; adds SQLite WAL + thread lock and executor offloading for the HA Brain ledger, `user_access_policies` server-side RBAC (stripped from non-admin snapshots), non-admin kind guard, `MAX_SHARED_CONFIG_BYTES=32768`, and 30/60s rate limiting.
  - **Household & First-Launch Polish (`ClimateComfortAndRulesUi.kt`, `HouseholdCareAndHandoverUi.kt`, `SampleHomeCatalog.kt`, `SampleHomePreviewSheet.kt`)**: Unlocks Comfort Feel Pulse for non-admin members, persists the Handover Sheet locally, and enriches the interactive *Oakridge* Sample Home preview.
- **Tactile Atelier, Approach & Bloom & Living Ripple Canvas**:
  - **Shared Physics & Micro-Acoustics (`CoreTactileAndSpatialPhysics.kt`, `TactileAndSpatialPhysics.swift`, `TactileAudioEngine.kt`, `TactileAtelierUi.kt`)**: Adds rotary detent inertia, 2 ms damped impulse PCM micro-clicks muted during Quiet Hours, `WeightedRotaryDial`, `DirectPullSlattedBlind`, `MagneticDeadboltThrowControl`, and `AmbientOptics` sun/Kelvin rim lighting across cards.
  - **Approach & Bloom + iOS Ambient Parity (`MotionWakeService.kt`, `ApproachBloomBar.kt`, `AmbientDisplayOverlay.kt`, `MainOverlaysAndModesHost.kt`, `AmbientModeExtras.swift`, `AmbientModeView.swift`, `RootView.swift`)**: Progressive face-confidence ambient wake bloom on wall tablets plus Photo Frame, Weather Mood, Full-Screen Now Playing (`#F0C694` warm neutral glow), and touch-origin wake bloom on iOS.
  - **Living Ripple Canvas (`LivingRippleCanvasUi.kt`, `SpatialFloorplanUi.kt`, `Areas.kt`, `MainLivingSpaceHosts.kt`)**: Interactive 2D floorplan modes (*Explore*, *Paint Lights*, *Drag Audio*, *Domino Wave*).
- **Tap-to-Enter Magic Pass (`magic_pass.py`, `CoreMagicPassAndMemory.kt`, `MagicPassAndMemory.swift`, `MagicPassIssuerUi.kt`, `GuestModeSetupDialog.kt`)**:
  - Scoped HMAC-SHA256 guest passes (`hc1.<b64>.<sig>`) with QR encoding, NFC NDEF URI preparation, active list & one-tap revocation, XSS-escaped mobile HTML portal with Wi-Fi card, strict domain/service/room allowlists blocking locks/alarms/cameras/switches, clamped temperature/volume limits, and expiry sweeps.
- **Private House Memory, Bill-Zero Energy MPC, Care Circle & Privacy Shield** *(100% local — zero feature subscriptions)*:
  - **House Memory & Causal Black Box (`ledger.py`, `HouseMemoryBlackBoxUi.kt`, `HouseholdDFeatureUi.kt`)**: Causal chain `explain_entity` provenance dialog, optional FTS5 local memory search with `LIKE` fallback, *While You Were Out* storyline, and local Home Dossier / Equipment Drift notes.
  - **48-Step Energy MPC & Local Bill Parser (`energy_arbiter.py`, `CoreEnergyMpcAndCare.kt`, `EnergyMpcAndCare.swift`, `EnergyMpcAndPaybackUi.kt`, `EnergyArbiterAndPvUi.kt`)**: RC thermal envelope estimator, 48-step MPC planner, 14-day counterfactual replay, local Snap-Your-Bill regex tariff parser, and Overview *Weekly Solar Payback Receipt*.
  - **Care Circle, Privacy Shield & Safety Passport (`CareCircleAndPrivacyShieldUi.kt`, `CoreEnergyMpcAndCare.kt`, `EnergyMpcAndCare.swift`, `SecurityAndHealthUi.kt`, `MainOverviewCardsHost.kt`)**: *Gentle Pulse* Dinner Bell, exact GF(256) 2-of-3 Household Heirloom Recovery, *Privacy Shield* (`0.0W Verified` camera cutoffs & Silent Duress PIN), and *Glasshouse Safety Passport* SHA-256 Merkle root.

### Documentation & Media
- **Refreshed Screenshots & Screencasts (`docs/screenshots/`, `README.md`)**: Re-captured synthetic *Oakridge House* light/dark phone and tablet Overview, 2D Floorplan (*Living Ripple Canvas*), Climate, Weighted Rotary Dial detail, Energy, and Appearance settings stills, plus smooth crossfaded `demo-phone.{mp4,gif}` and `demo-tablet.{mp4,gif}` walkthroughs.

## [0.27.4] - 2026-12-29

### Fixed & Cleaned Up
- **iOS Simulator CI Runner (`.github/workflows/ios.yml`)**: Switched `Build HouseConsole & HouseWidgets (iOS Simulator)` from queued/retired `macos-15-intel` to Apple Silicon `macos-15`.
- **Play Store Lint Baseline Burn-Down (`82 → 7` entries)**: Removed `65` unused `<string>` resources (`app/src/main/res/values/strings.xml`, deleted `values-en-rUS/strings.xml`), migrated all `4` `ConfigurationScreenWidthHeight` usages (`AreaDetail.kt`, `MainActivity.kt`) to `LocalWindowInfo.current.containerSize`, resized `ic_widget_{light,bolt,lock}.xml` from `18dp` to `13dp` and refactored `widget_house_status.xml` / `widget_energy_mini.xml` roots to `RelativeLayout` with `drawableStart` tile headers (eliminating `3` `UseCompoundDrawables` and `2` `NestedWeights`), switched `OnDeviceGemmaManager.kt` free-space checks to `StorageManager.getAllocatableBytes`, and pruned `app/lint-baseline.xml` down to `7` intentional security/manifest/CarApp entries (`0` errors, `0` unbaselined warnings, `0` `LintBaselineFixed` hints).
- **Monolith Burn-Down & File-Size Baseline Ratchet (`tools/file-size-baseline.txt`)**: Extracted `MainOverlaysAndModesHost.kt` (`506` lines; `MainActivity.kt` `3,200 → 2,873`) and `HaSocketFamilyAndComms.kt` (`408` lines; `HaSocket.kt` `2,408 → 2,050`), ratcheting `tools/file-size-baseline.txt` downward (`393` exported Kotlin files passing).

### Documentation & Media
- **Refreshed Climate Screenshots (`docs/screenshots/`, `README.md`)**: Re-captured synthetic *Oakridge House* light/dark phone and tablet Climate stills (`mobile-climate{,-dark}.png`, `tablet-climate{,-dark}.png`) plus unified rounded `24h History & Performance` detail stills (`mobile-climate-detail{,-dark}.png`).

## [0.27.3] - 2026-12-29

### Changed & Cleaned Up
- **Play Store Lint Burn-Down & `UseKtx` Cleanup (`app/lint-baseline.xml`, `MainActivity.kt`, `SettingsHubSections.kt`, `TactileCraftPolishUi.kt`, `FollowMeAudioCoordinator.kt`, and 52 `:app` Kotlin files)**: Pruned `163` resolved entries from `app/lint-baseline.xml` (`−1,803` lines; `245 → 82` intentional/localization entries remaining; `0` errors, `0` unbaselined warnings, `0` `LintBaselineFixed` hints), completed all `135` Android KTX conversions (`SharedPreferences.edit`, `toUri`, `Bitmap.scale`, `toColorInt`, `Bitmap.get`, 3-arg `createBitmap`), fixed `19` `AutoboxingStateValueProperty` warnings in `MainActivity.kt` (`3200 → 3198` lines) plus `AutoboxingStateCreation`, `ModifierParameter` (`FadePreviewArcBadge`), and `ComposableNaming` (`FollowMeAudioHandoffEffect`).
- **Resource, Adaptive Icon & Widget Hygiene (`app/src/main/res/`, `app/src/kiosk/res/`, `AndroidManifest.xml`)**: Deleted 10 unused pre-API-26 `mipmap-{mdpi..xxxhdpi}/ic_launcher{,_round}.png` assets (`minSdk = 28` uses `mipmap-anydpi/` adaptive icons) and dead `widget_brand_badge.xml`, moved kiosk-only `device_admin_policies.xml` and `kiosk_admin_description`/`kiosk_media_listener_label` into `app/src/kiosk/res/`, split duplicate manifest deep-link `<data>` attributes, added `baselineAligned="false"` to `widget_energy_mini.xml`, and extracted all `29` hardcoded widget strings into `app/src/main/res/values/strings.xml`.

### Documentation & Media
- **Refreshed Overview Screenshots (`docs/screenshots/mobile-overview.png`, `docs/screenshots/mobile-overview-dark.png`)**: Re-captured synthetic *Oakridge House* light and dark phone Overview stills (`1080×2400`) reflecting the `14.dp` checklist-to-people spacing polish.

### Release Builds
- **Signed Release APKs (`release.sh`, `versionCode 521778`)**: Built and published signed release APKs and OTA manifests with the slimmed adaptive resources and KTX cleanup for Wall Tablet Kiosk (`house.apk`, `0.27.521778`, `81M`), Phone (`house-phone.apk`, `0.27.521778-phone`, `81M`), Google TV (`house-tv.apk`, `0.27.521778-tv`, `3.1M`), Wear OS (`house-wear.apk`, `0.27.521778-wear`, `3.9M`), and Kiosk Launcher (`house-launcher.apk`, `1.0.521778`, `66K`).

## [0.27.2] - 2026-12-29

### Added & Deepened
- **iOS SwiftUI Parity & `HouseWatchTests` (`SampleHomePreviewView.swift`, `EnergyArbiterAndProofViews.swift`, `LightingAndMediaParityViews.swift`, `CareAndHandoverViews.swift`, `HouseholdCareAndHandover.swift`, `ios/project.yml`, `.github/workflows/ios.yml`)**: iOS SwiftUI parity views for `v0.26–v0.27` capabilities, `HouseCore` Swift 6 parity models and tests (`145/145`, `62.55%` line coverage), and a `HouseWatchTests` target wired into CI.
- **Contract Codegen, Protocol Compatibility, HA Sync v2 & IA Polish (`tools/generate_contracts.py`, `shared-contracts/generated/contract_manifest.json`, `ProtocolCompatibility.kt`, `HaSocket.kt`, `MainActivityBars.kt`, `store.py`, `push_hub.py`, `websocket_api.py`, `EnergyArbiterAndPvUi.kt`, `FamilyMessagesUi.kt`, `FamilyMessageBubbleUi.kt`, `HouseholdCareAndHandoverUi.kt`, `MainOverviewSpaceHost.kt`, `TvRoomsAndClimateScreens.kt`, `WearApp.kt`)**: Generated contract manifest verification, fail-closed protocol semver read-only banner, cross-device HA Brain sync for `active_comfort_profile` and alert `"Snooze 20m"`, 14-day Recorder daily meter history for Measured Bill-Impact Proof, urgent message `"Seen by ..."` read-receipt aggregation with 5-minute unread nudge, Day-7 multi-card vote with Overview muting, and Weather vs Room Climate IA clarity on Google TV and Wear OS.
- **Monolith Extractions, Lint Burn-Down & Parallel Android CI (`LightsCoreControlsUi.kt`, `ClimateMouldAndTariffUi.kt`, `EnergyFlowDiagramUi.kt`, `FamilyAlertsAndPlacesUi.kt`, `tools/file-size-baseline.txt`, `app/lint-baseline.xml`, `app/src/main/res/mipmap-anydpi/`, `.github/workflows/android.yml`)**: Extracted 4 monolith UI slices, ratcheted file-size baselines downward, moved adaptive icons to `mipmap-anydpi/`, pruned `94` resolved legacy lint entries from `app/lint-baseline.xml` (`−1,030` lines), and split Android CI into parallel jobs.

### Fixed & Hardened
- **AC Auto-Off End-to-End Reliability (`energy_arbiter.py`, `websocket_api.py`, `__init__.py`, `ConsoleCommandHelper.kt`, `AppConfig.kt`, `ClimateOverrideScheduler.kt`, `AssistantEngine.kt`, `BootReceiver.kt`, `test_sync_v2.py`, `AutoOffAndLocalNetworkFixTest.kt`)**: HA Brain server-side `timed_commands` support for climate overrides with sanitized `revert_data` and `climate.turn_off` → `set_hvac_mode(off)` fallback (allowing authenticated non-admin members on `climate.*`, keeping `cover.*`/`switch.*` admin-only), merged active local overrides across `SharedHomeConfig` sync, exact alarms when permitted with 6.5s `goAsync` REST fallback, 60s retry, and boot re-sync, clearing expired overrides only after confirmed execution.
- **Android 17 (`API 37`) Local-Network Prompt (`HouseApp.kt`, `Endpoints.kt`, `WledDiscoveryAndSync.kt`, `MdnsAndLanPairing.kt`, `LanPeerIntercomManager.kt`, `LightsEnhancementsUi.kt`)**: Removed eager `_wled._tcp.` mDNS discovery from `HouseApp.onActivityStarted`, gated NSD discovery/registration and LAN probes on Wi-Fi/Ethernet transport and `ACCESS_LOCAL_NETWORK`, and added on-demand **Scan LAN / Stop scan** controls in `LightsEnhancementsUi.kt`.
- **UI Layout Polish (`ClimateComfortAndRulesUi.kt`, `HouseholdOnboardingAndReceiptsUi.kt`, `Climate.kt`)**: Placed `OrderOutcomeHost` critical banners under `statusBarsPadding()` and `CommandReceiptTray` above the bottom navigation bar with one-tap clear and 8s confirmed auto-hide; added `14.dp` gap below `FirstWeekChecklistCard` above the Overview people strip; unified `24h History & Performance` and `Sleep hold & schedule` into single rounded expandable card bubbles in `Climate.kt`.

### Release Builds
- **Signed Release APKs (`release.sh`, `versionCode 521669`)**: Signed release APKs and OTA manifests for Wall Tablet Kiosk (`house.apk`, `0.27.521669`), Phone (`house-phone.apk`, `0.27.521669-phone`), Google TV (`house-tv.apk`, `0.27.521669-tv`), Wear OS (`house-wear.apk`, `0.27.521669-wear`), and Kiosk Launcher (`house-launcher.apk`, `1.0.521669`).

## [0.27.1] - 2026-12-29

### Added & Refactored
- **4-Module Gradle Extraction with Kover Floors (`:core-transport`, `:feature-lights`, `:feature-energy`, `:feature-climate`, `settings.gradle.kts`, `app/build.gradle.kts`, `android.yml`)**: Extracted pure-JVM HA/overlay/reliability/sync transport, lighting dynamics & quiet hours, virtual power modeling, and climate psychrometrics (`ClimatePsychrometrics.kt`) out of `:app` into standalone Kotlin JVM modules with `minBound(50)` Kover gates and updated static CI/export gates (`export-public.sh`, `check_file_size.py`, `check_module_reachability.py`, `check_motion_tokens.py`).
- **12-Screen Golden UI Snapshot Regression Suite (`GoldenUiSnapshotRegressionTest.kt`, `golden_ui_snapshots.json`, `replay_and_snapshot_diff.py`)**: Deterministic Compose semantic golden snapshot verification across Light, Dark, `1.3×` large font, and `MotionLevel.STILL`, wired into `replay_and_snapshot_diff.py --self-test` (`--check-ui-goldens`).

### Fixed & Polished
- **Home Assistant Event-Loop Thread Safety (`__init__.py`, `ha_runtime.py`)**: Fixed executor-thread `hass.async_create_task` bus listener errors by passing `async def _run_repairs_audit` directly and decorating `_on_call_service`/`_on_state_changed` with `@callback`.
- **Live Ledger, Meter, Streak & Dialog Polish (`HouseholdCareAndHandoverUi.kt`, `EnergyArbiterAndPvUi.kt`, `MainOverviewSpaceHost.kt`, `HouseholdOnboardingAndReceiptsUi.kt`)**: Wired `MeasuredProofAndUtilityCard` to live `house_control/get_ledger` reliability summaries (with local receipt fallback) and real measured `dailyNetCost * 30.0` estimates, wired persisted `settled_streak_nights` into `MorningWhisperEngine`, converted `PrintableHandoverPacketDialog` to the standard bounded `Dialog` shell, and hardened `FirstWeekChecklistCard` / `BedtimeQuietCheckDialog` for non-`HouseApp` preview/test contexts.

### Documentation & Media
- **Refreshed `v0.27` Synthetic Screenshots & Walkthroughs (`docs/screenshots/`, `README.md`)**: Added `mobile-sample-home.png`, refreshed phone/tablet light & dark Overview, Energy, and Appearance stills, and transcoded compact `demo-phone.mp4/.gif` (`188 KB`) and `demo-tablet.mp4/.gif` (`174 KB`) walkthroughs.

### Release Builds
- **Signed Release APKs (`release.sh`, `versionCode 521552`)**: Built and verified signed release APKs and OTA manifests for Wall Tablet Kiosk (`house.apk`, `0.27.521552`), Phone (`house-phone.apk`, `0.27.521552-phone`), Google TV (`house-tv.apk`, `0.27.521552-tv`), Wear OS (`house-wear.apk`, `0.27.521552-wear`), and Kiosk Launcher (`house-launcher.apk`, `1.0.521552`).

## [0.27.0] - 2026-12-29

### Added
- **Event Ledger, Replay Diff & Household Care / Handover (`ledger.py`, `CoreEventReplayAndScorecard`, `CoreHouseholdCareAndHandover`, `HouseholdCareAndHandoverUi`, `replay_and_snapshot_diff.py`)**: SQLite-backed, scrubbed, bounded HA event ledger (`house_control/get_ledger`, `house_control/record_receipt`, `"event_ledger"` capability), offline replay & snapshot diff verifier, `ReliabilityScorecardEngine`, `MeasuredBillImpactEngine`, `UtilitySplitEngine`, actionable alert ownership (`"I've got it"` / `"Snooze 20m"`), `"Seen ✓"` urgent read receipts, Kids' Bedtime Quiet Check + Settled Streak, printable/Markdown Outage & Handover Sheet (`PrintManager`), and Day-7 calm card vote.
- **Calm UX, Sample Home Preview, Glance/Tuning Density & Live Command Receipts (`SampleHomeCatalog`, `SampleHomePreviewSheet`, `CalmUxAndExplainersUi`, `FirstWeekAndFeelPulse`, `HouseholdOnboardingAndReceiptsUi`, `OptimisticStateOverlay`, `MenuOrder`)**: Interactive `"Try a sample home"` setup preview, plain-language titles and `?` explainers, `DENSITY_GLANCE` default with Glance/Tuning toggle and progressive disclosure, 3 one-tap Phone Dock presets (unlocked for non-kid members), First-Week setup checklist, 2-column Comfort + Feel Pulse with Undo, Waste Bin mapper dialog, and last-5 live Command Receipt tray.
- **Authenticated LAN, Encrypted Pairing/Backups & Contract Schema (`CoreLanAuthAndPairing`, `PortableHouseholdBackup`, `TvPairingServer`, `LanPeerIntercomManager`, `SettingsHubSections`, `shared-contracts/schema.json`, `verify_contracts.py`)**: Ephemeral P-256 ECDH/HKDF/AES-GCM TV `/pair-v2` (default `426 Upgrade Required` on LAN cleartext `/pair`), HMAC-SHA256 PSK LAN intercom auth, encrypted `SCHEMA_ENC_V1` portable household backups, `LocalMcpAllowlistEditor`, `TlsPinInspectorDialog`, 24h push E2E key rotation grace + 128-ref durable replay ledger, JSON contract schema + semver (`protocolVersion 2.1.0`, `minClientProtocol 2.0.0`), and CAS `expected_version` / `version_conflict` concurrency guards across 8 HA WebSocket mutators.
- **Tactile Craft Polish (`TactileCraftPolishUi`, `MagicHomeArcAndThrowUi`, `MediaSkinsAndPartyUi`, `MainActivity`)**: Live Wall Readability Preview (`Night Dim` + `1.3× Text`), compressed 1:10 `FadePreviewArcBadge` on `HorizonSunArcControl`, `"MOVE AUDIO"` 600 ms curved handoff arc, `TouchOriginWakeBloom` from swallowed wake-touch coordinates, and `Motion.SpringFocus` animated valve radio dial needle (all gated on `MotionLevel.STILL`).

### Changed & Fixed
- **Truthfulness, Security Closure, CI & Motion Gates**: Aligned all modules to `0.27.0`, removed speculative tap-booked energy savings & CarPlay claims, auto-restored peak-shift overrides, normalized DayPlanner °F/°C, guarded malformed HA frames, closed non-admin `policyReady` Swift gap, hardened `proxyImage` traversal/path blocks and strict RFC1918 local-host checks, deleted legacy PAKE v1 helpers, restricted non-admin `"switch"` timed commands, failed closed on missing `.export-blocklist`, enforced `MotionLevel.STILL` & shared `Motion` tokens across Android/TV/iOS, added split Play Store lint baseline + Kover/Swift coverage floors + APNs entitlement, and updated all tests (`50` `:core-ha`, `453` `:app` across 3 flavors, `20` `:tv`, `13` `:wear`, `3` `:launcher`, `37` HA Python, `141` Swift 6).

### Release Builds
- **Signed Release APKs (`release.sh`, `versionCode 521421`)**: Built and verified signed release APKs and OTA manifests for Wall Tablet Kiosk (`house.apk`, `0.27.521421`), Phone (`house-phone.apk`, `0.27.521421-phone`), Google TV (`house-tv.apk`, `0.27.521421-tv`), Wear OS (`house-wear.apk`, `0.27.521421-wear`), and Kiosk Launcher (`house-launcher.apk`, `1.0.521421`).

## [0.26.2] - 2026-12-29

### Removed & Cleaned Up
- **Legacy `v0.19` Engine Cleanup (`MainActivity.kt`, `MainOverviewSpaceHost.kt`, `OverviewHighlightsUi.kt`, `SpatialFloorplanUi.kt`, `Energy.kt`, `HouseholdMagic.kt`, `HouseholdMagicCards.kt`, `MagicHomeArcAndThrowUi.kt`, `Settings.kt`, `AppConfig.kt`)**: Removed 7 legacy heuristic engines (`AttentionGravityEngine`, `HouseRunwayEngine`, `ChoreSlipstreamEngine`, `EmpathyPulseEngine`, `WattageStethoscopeEngine`, `HelioTwinEngine`, and `SolarSoilingAnalyzer`) along with their unused UI cards, `"Follow-Me Alert Routing"` toggle, `EntityConfig` fields (`attentionGravityEnabled`, `glareGuardedRoomIds`), and obsolete unit tests (`−1,798` net lines). Relocated `ChameleonVeilOverlay` to `MagicHomeArcAndThrowUi.kt`, simplified `TodaysHighlightsCard` to `MorningWhisperEngine.MorningBrief`, and retained legacy preference keys (`energy_savings_prefs`, `heliotwin_prefs`, `solar_soiling`) in `SignOutScopeManifest.kt` so upgraded installs continue wiping stale files on sign-out.
- **File-Size Baseline Ratchet (`tools/file-size-baseline.txt`)**: Ratcheted `21` shrunk Kotlin files down by `−551` total baseline lines (`SpatialFloorplanUi.kt −96`, `HouseholdMagic.kt −87`, `Lights.kt −65`, `FamilyLocatorCore.kt −48`, `Energy.kt −46`, `MainActivity.kt −34`, `Overview.kt −30`, `Media.kt −30`, plus 13 smaller reductions; `386` Kotlin files passing).

### Release Builds
- **Signed Release APKs (`release.sh`, `versionCode 521263`)**: Built and verified signed release APKs and OTA manifests for Wall Tablet Kiosk (`house.apk`, `0.1.521263`), Phone (`house-phone.apk`, `0.1.521263-phone`), Google TV (`house-tv.apk`, `0.1.521263-tv`), Wear OS (`house-wear.apk`, `0.1.521263-wear`), and Kiosk Launcher (`house-launcher.apk`, `1.0.521263`).

## [0.26.1] - 2026-12-29

### Fixed & Hardened
- **Full-Codebase Bug, Security, Reliability & Lint Hardening**: Fixed HA `house_control` schedule `rescue_on`/overnight handling, arbiter `meter_stale`/finite-watt/battery-discharge cascade, open-window per-HVAC aggregation, timed-command entity/service allowlists, `presence.py` scanner penalties & per-area streaks, atomic backup restores, and clean unload lifecycle; hardened Kotlin `:core-ha`, `:app`, Swift `HouseCore`, `:tv`, and `:wear` (fail-closed `policyReady` & `currentUser == null`, strict IPv4/origin/`Host`/traversal checks, cleartext redirect blocking, `LocalMcpGateway` `allowLan = false`, E2E push fail-closed, `SignOutSweeper` retained-key sweep, `PowerBreakdown` availability-only staleness, global `icon_seamless` ensemble model, WebRTC→HLS fallback, `ExoPlayer` `AndroidView` updates, imperial Wear/TV conversions, `MotionLevel.STILL` gating, and `collectAsState()` fixing all 4 Play Store lint errors); added `tools/check_secrets.py` to `export-public.sh`, scrubbed comments/fixtures, and added targeted regression tests across every platform (`35` HA, `140` Swift 6, `43` `:core-ha`, `19` `:tv`, `13` `:wear`, `3` `:launcher`, `451` `:app` across all 3 flavors).
- **Refreshed `v0.26` Media (`docs/screenshots/`, `README.md`)**: Re-captured synthetic *Oakridge House* light/dark phone and tablet stills (`climate`, `weather`, `energy`, `media`) plus `demo-phone.mp4/.gif` (`558 KB`) and `demo-tablet.mp4/.gif` (`461 KB`).

## [0.26.0] - 2026-12-29

### Added
- **Dedicated Weather Space & Rooms Climate Sub-Tab (`SpaceMigration`, `Shell.kt`, `MainLivingSpaceHosts.kt`, `MainSystemsSpaceHosts.kt`, `RootView.swift`)**: Moved Climate into the Rooms space (`Rooms | Lights | Blinds | Climate`) and promoted Weather to its own top-level Space across Android, iOS, and shared contracts.
- **Solar Surplus Arbiter, Clear-Sky PV Health, Active Load-Shedding & Open-Window HVAC Holds (`CoreEnergyArbiterAndPvHealth`, `CoreEnergyProtection`, `energy_arbiter.py`, `EnergyArbiterAndPvUi`, `ClimateComfortAndRulesUi`, `EnergyArbiterAndReliability.swift`)**: Priority-ordered Solar Surplus Arbiter with Home Battery rank and 2-minute `BatteryPlausibility` guard, 80th-percentile 180-day Clear-Sky PV Panel Health detector with frozen alert reference and capacity reset, active grid load-shedding with hysteresis, per-room open-window HVAC holds, adaptive reading freshness (`2.5×` cadence, `2m–30m`) with `OUTDATED` exclusion from `PowerBreakdown` totals, phone metered-plug tap guard, disabled-camera blurred `"Monitoring off"` state, and HA Brain WebSocket persistence with non-admin redaction.
- **Order Confirmation, Timed Commands, Optimistic Holds, Comfort Profiles, Rule Conflicts & Weather Confidence (`CoreReliabilityAndRules`, `OptimisticStateOverlay`, `WeatherEnsembleClient`, `ScheduleStudioUi`, `ClimateIntelligence`)**: Non-retrying pulse order outcome watchdogs (`15s`/`60s`), restart-safe HA Brain timed commands, `ExpectedStates` ~20s optimistic holds (`±2%` tolerance) and `CoverMotionEstimator` (`250ms/%`), generalized cross-rule conflict detection ignoring mutually exclusive conditions, Named Comfort Profiles (`Home | Eco | Night | Away` + 3-day frieze), and opt-in Open-Meteo multi-model / 40-member ensemble Weather Confidence softening aggressive pre-cool/pre-heat hints when `LOW`.
- **Direct Music Assistant Link, Party Mode Jukebox, Optional Retro Media Skins, IR Amp Ramp & Kiosk Sleep Polish (`MusicAssistantClient`, `MediaSkinsAndPartyUi`, `MediaLibraryDialog`, `MediaControlEngine`, `AmbientDisplayOverlay`, `KioskExperienceUi`)**: Optional direct MA WebSocket link (`HaUrlPolicy` URL validation, encrypted token storage) with podcasts (`-15s/+30s`), audiobook chapters and resume, audio quality badges, guest-safe Party Mode Jukebox overlay, opt-in `"Modern | Shelf & Hi-Fi"` display skins (CD spine shelf, cassette tape deck, newsstand/paperback, valve radio dial — all animations frozen in `MotionLevel.STILL`), single-flight IR amplifier volume ramp (`450→260→90ms`, drops unsent steps on release), and kiosk wake-touch swallowing plus stay-awake/wake-on-music-start polish.
- **TOFU TLS Certificate Pinning, Optional E2E Encrypted Push & Draft-Only AI Floorplan Review (`TlsPinningAndPushCrypto`, `DoorbellPush`, `FloorplanProposalEngine`, `FloorplanProposalSheet`, `LocalMcpServer`)**: Platform-first `X509ExtendedTrustManager` TOFU SHA-256 certificate pinning per `host:port` (fail-closed without host context, explicit rotation warning), optional AES-256-GCM E2E encrypted UnifiedPush envelopes (`AAD = ref`) with PIN-gated key/pin management in Settings, and admin-gated draft-only MCP `propose_home_plan` tool (`<= 64 KB`) + review sheet before mutating pins.

### Fixed
- **WebRTC Cameras, Family Locator Deduplication, Family Messaging & Overview Edit Bar**: Fixed SDP transceiver m-line order (`audio` → `video` → `dataChannel`) with 18s timeout and live preview fallback/retry; fused `device_tracker.house_console_*` with `person.*` for non-admin sessions; fixed phone chat layout, bottom dock clearance, pending relay merge, and 401 refresh retry; switched `OverviewEditBar` to `FlowRow` with `maxLines = 1, softWrap = false`.

## [0.25.0] - 2026-12-28

### Added
- **Unified Room TV Stack, Observed/Hybrid Power Truth & Presence-Routed TV Voice (`CoreTvAndMediaControl`, `tv_rooms.py`, `TvRoomsAndLighting.swift`, `TvRemoteAndMediaUi`, `TvRoomConfigUi`)**: Admin-configured Room TV bundles (`TV + Streamer Media + Remote + AVR Audio + HDMI Input`) via `house_control/configure_tv_rooms` & `house_control/tv_command`, `Observed / Inferred / Hybrid` power truth (`"TV off · Streamer awake"`), optional HDMI-CEC wake, `ApplePlaybackGuard` two-sample resume guard, `MediaVolumeCoordinator` (80 ms drag debounce + `volumeLimitPct` clamp), server-backed `tv_sleep_timers`, 3-mode phone (`Remote | Favorites | 123`) & tablet Remote Sheet, shared `inherit/extend/custom` bookmarks, Senior/Simple/Guest `TvQuickCompactCard`, and fail-closed room-aware TV voice routing.
- **Role-Aware Room Lighting, Music Mood Sync & Local WLED Discovery/DDP (`CoreWledAndAudioDsp`, `MediaControlEngine`, `WledControllerCoordinator`, `LightsEnhancementsUi`)**: Fixture Roles (`OVERHEAD`, `TV_BIAS`, `STRIP_ACCENT`, `PATHWAY`, `TASK`), role-aware Movie Dim hysteresis & Music Mood Sync, uniform `fadeSec` transitions across `Lights.kt`, categorized gentle WLED effects, bounded `_wled._tcp.` discovery (`<= 64` RFC1918), tri-state WLED reachability, 1-tap Identify pulse, session-only silence-frozen 3-band Music Reactive DDP (`:4048`), pastel bulb tint preservation, warm neutral dark-cover glow, TV `Night Min Glow` (`3%` floor), TV room media controls, and `TvHoldToConfirmCard` on TV `"All Lights Off"`.

### Changed & Fixed
- **Security, LAN Hardening & Complete `MotionLevel.STILL` Gating**: Removed CGNAT/credentials acceptance in `Endpoints.swift`, enforced `isExpiredPolicy` in `UserAccessControl.allowedSubViews`, removed insecure fallback in `TvHaDataFetchers.selectReachableBaseUrl`, required non-null `Host` in `TvPairingServer`, removed PAKE v1 downgrade in `MdnsAndLanPairing`, hardened `LanPeerIntercomManager` headers/sockets/peer checks, gated `LocalMcpGateway` & sensitive token/push/alert actions under `showDeveloperTools` + PIN protection, wired `WakeRedrawWatchdog`, froze `ClapStateMachine` silence noise floor, verified Follow-Me handoff playback, gated all remaining animations cleanly on `MotionLevel.STILL`, fixed responsive phone/TV media spacing and TV focus-card rendering artifacts (`TvTheme.kt`), and refreshed `v0.25.0` screenshots, walkthrough screencasts, and `README.md`.

## [0.24.0] - 2026-12-28

### Added
- **Whole-Home BLE Occupancy Fusion, Carry Priority & Follow-Me Media Handoff (`CorePresenceFusion`, `house_control/presence.py`, `PresenceAndLatter.swift`, `PresenceFusionCard`, `FollowMeAudioCoordinator`)**: Direct HA Companion `ble_transmitter` TX compensation + `Private BLE Device` IRK tracking with unanchored Find My/FMDN cloud-beacon filtering, per-scanner 3-sample median + velocity-gated Kalman smoothing, `±25 dB` antenna trims, `6.0 dB` cross-floor penalty, multi-spot signatures (6 spots/area), `4s / 8dB` hysteresis, 5 occupancy fusion modes (incl. fail-closed `ble_and_sensor`) with anti-feedback exclusion (`HouseAreaOccupancyBinarySensor`), carry-priority arbitration (`Unplugged Wearable > Phone > Handheld > Tag > Docked`, `HousePersonAreaSensor`), opt-in `"Speak in room"` Intercom targeting for `person.<id>` / `occupied_areas`, and dwell-gated (`3–60s`) Follow-Me Music Assistant (`transfer_queue`) / speaker handoff.
- **Native HA Repairs Audit, Portable Backup & 7-Day Lux Calibration (`repairs.py`, `PortableHouseholdBackup`, `LuxCalibrationAndBackupUi`, `CoreWallPanelPolicy`)**: Event-driven Home Assistant `issue_registry` health auditing (`strings.json` / `translations/en.json`), secret-free `house_control.backup.v1` JSON export/restore with an inline **"Download backup first"** safety check, and 7-day Recorder illuminance curve auto-calibration (`Auto-calibrate 7d lux`).
- **Voice 8s Follow-Up, WAN Hysteresis Waterfall, Wall Panel Entities & Read-Only Sentinel (`CoreVoiceAndProviderPolicy`, `WanConnectivityMonitor`, `ProviderWaterfallRouter`, `WallPanelRuntime`, `house_control/sentinel.py`)**: 8s hands-free follow-up window respecting quiet hours and closing phrases, dual-probe WAN connectivity hysteresis (`Home Assistant Local OK · Internet Offline`), ordered AI/TTS fallback routing, dynamic HA wall-panel entities + restart settle refresh, and constant-time SHA-256 Grafana `Sentinel` webhook (`POST /api/house_control/sentinel/grafana`) with secret redaction and admin-only scoping.

### Changed & Fixed
- **Clean Architecture & Verification (`IntercomSmartTargetResolver`, `HaLatterClient`, `tools/check_module_reachability.py`)**: Consolidated Intercom speaker targeting (`MainActivity.kt` stays under cap), extracted `HaLatterClient`, and verified all cross-platform test suites (`:core-ha`, `:app`, `:tv`, `:wear`, `:launcher`, Kover, `phoneStore` lint, HA Python `25` tests, Swift `HouseCore` `133` tests), file-size (`358` public Kotlin files), strict reachability (`56/56`), and zero-secret checks.

## [0.23.0] - 2026-12-28

### Added
- **Lighting Schedule Studio Engine & 24h Timeline (`CoreLightScheduler`, `LightScheduleRuntime`, `ScheduleTimelineCard`, `LightScheduleEngine.swift`, `house_control/light_schedules.py`)**: Perceptual gamma smooth fades (`15s`–`60m`) with manual-override step-aside and transition-free final `turn_off`, Brightness & Colour Rescue (`< 5s` guard + explicit-service cancel), Smart Skip Next / Move Once / DST fold guard, sunrise/sunset `±180m` + `Not Before`/`Not After` clamps, interactive 24h timeline + weekly conflict ring + Shadow dry-run mode, dynamic floor/area targets filtering groups/wrappers with per-bulb Kelvin clamps, and SHA-256 daily vacation jitter with baseline restore.
- **Energy Watch Phase Headroom, Spot Pricing & Gap-Safe Ledger (`CoreEnergyInsights`, `EnergyWatchDetector`, `EnergyWatchCards`, `EnergyWatchEngine.swift`, `house_control/energy_watch.py`)**: Per-phase `L1`/`L2`/`L3` fuse headroom bars with 5m staleness guard, Today + Tomorrow spot price slots with forecast bands/solar share/negative pricing and debounced `Good Moment` / `EV Charge Now` triggers, gap/reset-safe meter ledger with `Approximate` badge + Gas `m³` billing, and Battery Arbitrage Plan (`Normal`/`Hold`/`Charge`/`Sell`) with provisional `carriedOverValue` separation.
- **Emergency Hardening, 2s Barge-In Pauses, Prompt Firewall & Voice/Tone Cues (`CoreLenaSafeties`, `LenaSafetiesRuntime`, `LenaSafetyAndExplainCards`, `LenaSafeties.swift`, `house_control/lena_safeties.py`)**: Spark-safe gas leak alerts (no switch toggles), sprinkler preservation during smoke fires, `unavailable != clear` hazard latching, `30s -> 2m -> 5m -> 15m` re-nag, away-vs-home ack split, one-tap 45s **Rehearse Emergency** audit, `2s`-on / `2s`-off alarm bursts + 4s rewind echo subtraction, tool-less `PromptInjectionFirewall` + untrusted HA name scrubbing, `"Kept Quiet"` / 14-day manual-undo respect, `"Maybe ask first"` voice confirmation, and ephemeral 5m whisper/tone scaling.

### Changed & Fixed
- **Documentation, Screenshots & HA Integration Overview (`README.md`, `home-assistant/README.md`, `home-assistant/install-ha.sh`)**: Updated `README.md` & `home-assistant/README.md` for Lighting Schedule Studio, Energy Watch, Emergency Rehearsal, Kept Quiet, and Prompt Injection Firewall, linked the `v0.23.0` Energy Watch, Home Today, and AI Firewall screenshots, and validated `install-ha.sh` deployment cleanly against Home Assistant's Python 3.14 runtime.
- **Safety, Gas Fallback & Decomposition (`HouseholdMagic.kt`, `EnergyWatchDetector.kt`, `GemmaConfig.kt`)**: Shrunk `HouseholdMagic.kt` by `-109` lines via `LenaSafetiesRuntime`, fixed initial empty-quarter fallback on daily gas sensors in `EnergyWatchDetector`, scrubbed all HA entity names inside `GemmaPrompts.buildHouseQueryPrompt`, and verified cross-platform tests (`core-ha`, Android `phone`/`phoneStore`/`kiosk`/`tv`/`wear`/`launcher`, HA Python, iOS `HouseCore`, Kover, and Play Store lint).

## [0.22.0] - 2026-12-28

### Added
- **Shared `:core-ha` & `HouseCore` Parity (`RoleAccessControl`, `CoreFrigateParser`, `CoreHaDeltaSync`, `HardwareIdRedactor`, `CoreFleetHealth`)**: Unified RBAC, Frigate/NVR parsing, compressed WebSocket delta synchronization, hardware/MAC/BSSID redaction, and **Screens & Consoles Fleet Health** (`ScreensAndConsolesFleetCard`, `FleetConsoleHealth.swift`) with battery, thermal, and screen wake monitoring.
- **Camera QR Setup & Account-Linked Invites (`QrDecoder`, `LanPairingQrScannerDialog`, `QrScannerSheet`, `LanPairingClient`)**: CameraX + pure-Kotlin ISO 18004 QR decoder supporting `housepair://`, HA URLs, and Companion JSON in Setup Wizard, iOS `QrScannerSheet` + `LanPairingClient`, and Home Assistant account picker chips (`haAccounts`) in `GuestModeSetupDialog` and `InviteToHomeLanDialog`.
- **On-Demand BLE Proximity Warmth Radar (`CoreBleProximity`, `BleProximityRadarDialog`, `BleProximityTracker.swift`, `BleProximitySheet.swift`)**: Foreground-only Bluetooth LE warmth radar with haptic/beep cues, HA Bluetooth proxy room hints, and find-device actions across Android and iOS.
- **Quick Intercom, Direct Voice Chat & Integration Parity**: Added `IntercomQuickDialog`, DM peer switching + voice-note playback in `SeniorFamilyChatDialog`, iOS `HouseholdDFeatures` & `NightSkyEngine` parity, `home-assistant/hacs.json`, and `docs/CARPLAY_ENTITLEMENT_CHECKLIST.md`.

### Changed & Fixed
- **Monolith Decomposition & Ratcheted File-Size Gate**: Split TV, Wear, App, and iOS (`AppState+*.swift`) monoliths and removed dead stubs, ratcheting `tools/file-size-baseline.txt` from `65` down to `38` legacy files.
- **Play Store (`phoneStore`) Audit & Manifest Hardening**: Added `CAMERA` + `VIBRATE` and `required="false"` hardware `<uses-feature>` entries, removed `ACCESS_BACKGROUND_LOCATION` from `phoneStore` with runtime UI guard in `FamilyTab`, and verified clean `:app:lintPhoneStoreDebug` + `--play-aab`.
- **Tests, QR Decoder Fixes & Cross-Module CI/Kover Gates**: Fixed module-center sampling and Version 4-M EC sizing in `QrDecoder`, expanded `ConsoleUiComponentsTest` to 18 Robolectric UI tests, enforced Kover `minBound` on `:app` (`21`), `:tv` (`20`), and `:wear` (`16`), and added HA Python tests and TV/Wear Kover gates to `.github/workflows/android.yml`.

## [0.21.0] - 2026-12-27

### Added
- **7 Unified Spaces Architecture**: Consolidated Android navigation from 15 flat tabs into 7 primary Spaces (**Home**, **Rooms**, **Family**, **Security**, **Climate**, **Energy**, **Manage**) with `SpaceSubViewBar` switching, strict sub-view RBAC isolation (`allowedSubViews`), `HomeTodaySecuritySubPane`, and high-contrast `SeniorScheduleDialog` / `SeniorFamilyChatDialog`.
- **Setup Doctor (`EntityHealthDoctor`, `EntityDoctorAdapter`, iOS `EntityDoctorAdapter.swift`)**: Admin-only setup health scanner across Android and iOS that surfaces missing, unavailable, or area-unassigned entities and requires explicit per-patch confirmation before altering config.
- **Real NVR / Frigate Event Clip Playback (`NvrClipModels`, `CameraClipTimelineUi`, iOS `NvrClipModels.swift`)**: Added **Live Stream** / **Recorded Clips** toggle, event-kind filters, 24h density scrubber, `ExoPlayer`/`AVKit` muted clip playback, same-origin/LAN SSRF guards, camera RBAC enforcement, and cache clearing on Sign Out / Guest Mode.
- **Google TV Night Sky & Motion Parity**: Shared `:core-ha` astronomic `NightSkyEngine`, full Google TV constellation/star/moon ambient dome, `MontserratTypography`, `TvMotionLevel` (`Full`/`Reduced`/`Still`), unified EV power display, and accurate camera counts.
- **Robolectric Compose UI Suite & Raised Kover Gate**: Added 13 Robolectric Compose UI tests (`ConsoleUiComponentsTest`) across 7-Space RBAC, lock safety, sweep receipts, double-dose checks, Guest PIN gate, Setup Doctor, NVR clips, and Privacy/Care dialogs, and raised Kover `minBound` to `20`.

### Changed & Fixed
- **Mega-File Splits & Strict File-Size Ratchet**: Split `AmbientScreen.kt`, `NetworkUi.kt`, and `Vehicles.kt` into focused components (`ui/ambient/`, `ui/network/`, `ui/vehicles/`) alongside 11 extracted helpers/dialogs, ratcheting `tools/file-size-baseline.txt` down from `71` to `65` legacy baselined files with zero violations.
- **Icons, Contrast, Motion & Security**: Added 20 missing MDI SVG icons (`MdiIconsCoverageTest`), high-contrast `t.onAccent` buttons, 48 dp touch targets, complete `LocalReducedMotion` loop gating, Media3 `@OptIn(UnstableApi::class)` lint fixes, `LauncherPrefs` salted PBKDF2 PIN protection, same-origin no-redirect media auth, iOS guest QR PIN guard, zero-config `install-ha.sh` helpers, and `ios.yml` (`secret-scan` + `macos-15-intel`).

## [0.20.0] - 2026-12-27

### Security & Safety
- **Fire & Leak Emergency Priority + Alarm Tone**: Prioritizes life-safety sensors (`smoke` > `carbon_monoxide`/`gas` > `safety` > `alarm` > `moisture`), plays a repeating `STREAM_ALARM` alert sound with high-priority phone push confirmation, removes the non-functional sound monitor toggle, and turns heater/cooler switches OFF when a paired virtual-thermostat temperature sensor drops out or runs over 3 hours.
- **Privacy, Wi-Fi Pinning & Hold-to-Unlock**: Fails closed on unverified/unknown Wi-Fi SSIDs when pinned to an `http://` Home Assistant URL, defaults `externalMapLookupsEnabled` to `false`, allows any adult to pause their own location while clearing trails, requires hold-to-unlock on locked doors, excludes garage/gate covers from `Open All`, and protects Sign Out / Access Policy edits behind Admin PIN.

### Added
- **Family Front Page, Goodnight/Leaving Receipt & Interactive Care**: Prioritized Calendar Agenda, Kids' Routines, Kitchen Fridge Board, and Bedtime Checklist; added per-device Goodnight/Leaving Sweep Receipt with **Retry Failed**, non-admin shared routine sync, `"I'm coming"` reply banner, `"Why did this happen?"` entity inspector, Care Log double-dose guard, washing claim suppression, real HA history rewind interpolation, `"Who Can See Me"` privacy summary, Lost Phone ring, and calm arrival/night highlights.
- **Optional Dual-Mode Home Assistant Brain (`home-assistant/`) & Push Sync**: Added the zero-YAML `house_control` Home Assistant integration with `install-ha.sh` (versioned storage, Virtual Thermostat failsafe, Promises evaluator, shared `ack_baton`/`claim_appliance`, and real-time `house_control/subscribe` delta push hub), automatic HA-first delegation with seamless on-device fallback, and role-safe QR invites (`Adult`/`Teen`/`Child`).
- **Shared `:core-ha` Module & TV Truthfulness**: Extracted `:core-ha` (`HaUrlPolicy`, `HouseControlProtocol`, `HaEntityAndBrainSync`) shared across phone/tablet, Google TV, and Wear OS with live `lovelace_updated` sync and iOS `HouseCore` parity; updated Google TV with truthful camera state badges (`LIVE`/`BUFFERING`/`SNAPSHOT`/`STALE`/`CONNECTING`/`OFFLINE`), restriction guards, sampled bitmap decoding, idle-gated animations, and OLED burn-in drift.

### Changed
- **Truthy Actions, Cleanup & Tablet Reliability**: Unified full house lock/cover verification and stale-data banners, surfaced real failures after service calls, serialized speaker duck/play/restore coordination (`SpeakerAnnouncementCoordinator`), decomposed `MainActivity.kt` into focused coordinators with bounded caches and demand-gated background loops, streamlined Settings into 8 plain categories, removed synthetic floorplan/demo cards, deleted unused modules, and tightened CI reachability and file-size gates.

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
