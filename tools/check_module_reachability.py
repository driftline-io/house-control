#!/usr/bin/env python3
"""
CI reachability gate (#1.1 / #2.1 / #5.1):
Verifies that all core feature modules and UI cards are referenced by at least one other production file.
"""
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "java"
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


def main() -> int:
    sources: dict[str, str] = {}
    for p in ROOT.rglob("*.kt"):
        sources[str(p)] = p.read_text(encoding="utf-8", errors="replace")

    orphans: list[str] = []
    for sym in TARGETS:
        def_marker_hits = 0
        external_hits = 0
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
        print(f"  {sym:26s} external_files={external_hits} (def_files={def_marker_hits})")
        if external_hits == 0:
            orphans.append(sym)

    if orphans:
        print(f"\nERROR: {len(orphans)} orphaned module(s) with 0 external callers: {orphans}", file=sys.stderr)
        return 1
    print(f"\nOK: All {len(TARGETS)} tracked modules are wired into production code.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
