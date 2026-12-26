#!/usr/bin/env python3
"""
CI reachability gate (#1.1 / #2.1 / #5.1):
Verifies that core feature modules and UI cards are referenced by production code.
Reports both total external callers and non-registry callers so tautological
RuntimeCapabilityRegistry entries cannot disguise dark code.
"""
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "java"
REGISTRY_FILENAME = "RuntimeCapabilityRegistry.kt"

TARGETS = [
    "WasteCollectionCard",
    "LowBatteryWatchCard",
    "SecurityReadinessCard",
    "LocalSoundMonitor",
    "RemoteAdminRouter",
    "AlarmAndTimerPolicy",
    "VoiceSatellitePolicy",
    "CompassNavPolicy",
    "BatteryLimiterPolicy",
    "AmbientPerfPolicy",
    "VirtualPowerEngine",
    "PlacesPolicy",
    "ModuleVisibilityPolicy",
    "LocalizationStrings",
    "RoomConsensusEngine",
]

# Modules that must have at least one real caller OUTSIDE RuntimeCapabilityRegistry.kt.
STRICT_NON_REGISTRY = {
    "WasteCollectionCard",
    "LowBatteryWatchCard",
    "SecurityReadinessCard",
    "VirtualPowerEngine",
    "PlacesPolicy",
    "LocalizationStrings",
    "SignOutSweeper",
    "ThemeSchedulePolicy",
    "NvrTimelineMath",
    "CapabilityLeaseArbiter",
    "ClockDriftFilter",
    "ReconnectBackoff",
}


def main() -> int:
    sources: dict[str, str] = {}
    for p in ROOT.rglob("*.kt"):
        sources[str(p)] = p.read_text(encoding="utf-8", errors="replace")

    all_targets = TARGETS + [s for s in sorted(STRICT_NON_REGISTRY) if s not in TARGETS]
    orphans: list[str] = []
    registry_only: list[str] = []
    for sym in all_targets:
        def_marker_hits = 0
        external_hits = 0
        non_registry_hits = 0
        for path, text in sources.items():
            if sym not in text:
                continue
            is_def_file = (
                f"class {sym}" in text
                or f"object {sym}" in text
                or f"fun {sym}" in text
            )
            if is_def_file:
                def_marker_hits += 1
            else:
                external_hits += 1
                if not path.endswith(REGISTRY_FILENAME):
                    non_registry_hits += 1
        tag = ""
        if non_registry_hits == 0 and external_hits > 0:
            tag = " [registry-only]"
            if sym in STRICT_NON_REGISTRY:
                orphans.append(f"{sym} (registry-only)")
            else:
                registry_only.append(sym)
        elif external_hits == 0:
            orphans.append(sym)
        print(f"  {sym:26s} external={external_hits} non_registry={non_registry_hits} (defs={def_marker_hits}){tag}")

    if registry_only:
        print(f"\nWARN: {len(registry_only)} legacy module(s) wired only via {REGISTRY_FILENAME}: {registry_only}")
    if orphans:
        print(f"\nERROR: {len(orphans)} orphaned/registry-only strict module(s): {orphans}", file=sys.stderr)
        return 1
    print(f"\nOK: All {len(all_targets)} tracked modules pass reachability ({len(STRICT_NON_REGISTRY)} strict non-registry).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
