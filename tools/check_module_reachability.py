#!/usr/bin/env python3
"""
CI reachability gate (#1.1 / #2.1 / #5.1 / Track 11):
Verifies that core feature modules and UI cards have real non-definition call sites
or references in production code outside RuntimeCapabilityRegistry.kt after stripping
comments and import declarations.
"""
import pathlib
import re
import sys

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
SCAN_ROOTS = [
    REPO_ROOT / "core-ha" / "src" / "main" / "java",
    REPO_ROOT / "core-transport" / "src" / "main" / "java",
    REPO_ROOT / "feature-lights" / "src" / "main" / "java",
    REPO_ROOT / "feature-energy" / "src" / "main" / "java",
    REPO_ROOT / "feature-climate" / "src" / "main" / "java",
    REPO_ROOT / "app" / "src" / "main" / "java",
    REPO_ROOT / "tv" / "src" / "main" / "java",
    REPO_ROOT / "wear" / "src" / "main" / "java",
]
REGISTRY_FILENAME = "RuntimeCapabilityRegistry.kt"

TARGETS = [
    "WasteCollectionCard",
    "LowBatteryWatchCard",
    "SecurityReadinessCard",
    "VirtualPowerEngine",
]

STRICT_NON_REGISTRY = {
    "WasteCollectionCard",
    "LowBatteryWatchCard",
    "SecurityReadinessCard",
    "VirtualPowerEngine",
    "CoreLightScheduler",
    "CoreEnergyInsights",
    "LightScheduleRuntime",
    "EnergyWatchDetector",
    "ScheduleTimelineCard",
    "PhaseFuseHeadroomCard",
    "SignOutSweeper",
    "ThemeSchedulePolicy",
    "ClockDriftFilter",
    "ReconnectBackoff",
    "SafetyAndTruthHelpers",
    "HouseholdDFeatures",
    "CareLogDialog",
    "FamilyPrivacyAuditCard",
    "TodaysHighlightsCard",
    "InviteToHomeLanDialog",
    "ConsoleNavController",
    "ConsoleCommandHelper",
    "HouseholdAutomationCoordinator",
    "SpeakerAnnouncementCoordinator",
    "HaUrlPolicy",
    "HouseControlProtocol",
    "SpaceMigration",
    "EntityHealthDoctor",
    "EntityDoctorAdapter",
    "NvrClipRepository",
    "CoreBleProximity",
    "CoreClimateRules",
    "CoreFleetHealth",
    "CoreHaDeltaSync",
    "CoreWallPanelPolicy",
    "CoreWearSyncContract",
    "HaRegistryLabels",
    "EmergencyEscalationPolicy",
    "RingPauseCadence",
    "PromptInjectionFirewall",
    "VoiceIdentityAndTone",
    "LenaSafetiesRuntime",
    "EmergencyRehearsalCard",
    "KeptQuietAndRespectCard",
    "CoreVoiceAndProviderPolicy",
    "WanConnectivityMonitor",
    "ProviderWaterfallRouter",
    "SentinelIncidentDeck",
    "VoiceFollowUpBanner",
    "HouseControlLatterProtocol",
    "CorePresenceFusion",
    "PortableHouseholdBackup",
    "HaLatterClient",
    "FollowMeAudioCoordinator",
    "PresenceFusionCard",
    "PortableBackupSettingsCard",
    "MediaVolumeCoordinator",
    "HaTvRoomClient",
    "WledControllerCoordinator",
    "TvRoomsOverviewSection",
    "TvRemoteSheet",
    "TvRoomConfigDialog",
    "CategorizedWledEffectsSheet",
    "RoomFixtureRoleAndMusicSyncCard",
    "CoreTvAndMediaControl",
    "CoreWledAndAudioDsp",
    "WakeRedrawWatchdog",
    "CoreEnergyArbiterAndPvHealth",
    "CoreEnergyProtection",
    "CoreReliabilityAndRules",
    "MusicAssistantClient",
    "OptimisticStateOverlay",
    "WeatherEnsembleClient",
    "TofuTlsManager",
    "FloorplanProposalEngine",
    "EnergyArbiterPvAndShedSection",
    "ClimateProfilesAndWindowSection",
    "FloorplanProposalReviewBar",
    "RetroMediaSkinContainer",
    "PartyJukeboxOverlay",
    "IrAmpVolumeController",
}


def strip_comments_and_imports(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    out_lines: list[str] = []
    for line in text.splitlines():
        trimmed = line.strip()
        if trimmed.startswith("import ") or trimmed.startswith("package "):
            continue
        # Remove // comments outside string literals simply
        if "//" in line:
            idx = line.find("//")
            before = line[:idx]
            if before.count('"') % 2 == 0:
                line = before
        out_lines.append(line)
    return "\n".join(out_lines)


def is_definition_file(cleaned: str, sym: str) -> bool:
    pat = re.compile(rf"\b(?:class|object|interface|fun|val|var)\s+{re.escape(sym)}\b")
    return bool(pat.search(cleaned))


def count_real_callsites(cleaned: str, sym: str) -> int:
    # Match call sites `Sym(`, member access `Sym.`, or type usage `: Sym` / `<Sym>`
    # while ignoring definition header `class/object/fun Sym`.
    without_defs = re.sub(
        rf"\b(?:enum\s+class|data\s+class|class|object|interface|fun)\s+{re.escape(sym)}\b",
        "",
        cleaned,
    )
    use_pat = re.compile(rf"(?:\b{re.escape(sym)}\s*(?:\(|\.)|[:<,]\s*{re.escape(sym)}\b)")
    return len(use_pat.findall(without_defs))


def main() -> int:
    sources: dict[str, str] = {}
    for scan_root in SCAN_ROOTS:
        if not scan_root.exists():
            continue
        for p in scan_root.rglob("*.kt"):
            sources[str(p)] = strip_comments_and_imports(
                p.read_text(encoding="utf-8", errors="replace")
            )

    all_targets = TARGETS + [s for s in sorted(STRICT_NON_REGISTRY) if s not in TARGETS]
    orphans: list[str] = []
    registry_only: list[str] = []
    for sym in all_targets:
        def_hits = 0
        external_uses = 0
        non_registry_uses = 0
        for path, cleaned in sources.items():
            if is_definition_file(cleaned, sym):
                def_hits += 1
            uses = count_real_callsites(cleaned, sym)
            if uses <= 0:
                continue
            if not is_definition_file(cleaned, sym):
                external_uses += uses
                if pathlib.Path(path).name != REGISTRY_FILENAME:
                    non_registry_uses += uses
            elif pathlib.Path(path).name != REGISTRY_FILENAME:
                # Self-file helper call outside definition declaration still only counts if non-definition external caller exists,
                # unless it's defined inline without external callers -> require external caller!
                pass
        print(
            f"  {sym:<26} external_uses={external_uses} non_registry={non_registry_uses} (defs={def_hits})"
        )
        if def_hits == 0 or external_uses == 0:
            orphans.append(sym)
        elif sym in STRICT_NON_REGISTRY and non_registry_uses == 0:
            registry_only.append(sym)

    if orphans:
        print(f"ERROR: Unreferenced target module(s): {', '.join(orphans)}", file=sys.stderr)
        return 1
    if registry_only:
        print(
            f"ERROR: Module(s) referenced ONLY in {REGISTRY_FILENAME}: {', '.join(registry_only)}",
            file=sys.stderr,
        )
        return 1
    print(f"\nOK: All {len(all_targets)} tracked modules pass real-callsite reachability ({len(STRICT_NON_REGISTRY)} strict non-registry).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
