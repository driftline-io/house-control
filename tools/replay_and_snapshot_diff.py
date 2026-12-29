#!/usr/bin/env python3
"""
Deterministic offline event replay and structural snapshot diff tool.
Replays scrubbed House Control event streams against HouseControlState without touching any live HA instance.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import pathlib
import sys
import types
from typing import Any

ROOT = pathlib.Path(__file__).resolve().parent.parent
COMP_DIR = ROOT / "home-assistant" / "custom_components" / "house_control"


def _load_store_module():
    pkg_name = "hc_replay_pkg"
    if pkg_name not in sys.modules:
        pkg = types.ModuleType(pkg_name)
        pkg.__path__ = [str(COMP_DIR)]
        sys.modules[pkg_name] = pkg
    for mod_name in ("const", "tv_rooms", "energy_arbiter", "store"):
        full = f"{pkg_name}.{mod_name}"
        if full in sys.modules:
            continue
        spec = importlib.util.spec_from_file_location(full, COMP_DIR / f"{mod_name}.py")
        mod = importlib.util.module_from_spec(spec)
        sys.modules[full] = mod
        spec.loader.exec_module(mod)
    return sys.modules[f"{pkg_name}.store"]


def replay_events(events: list[dict[str, Any]]) -> dict[str, Any]:
    store_mod = _load_store_module()
    state = store_mod.HouseControlState()
    for ev in events:
        kind = str(ev.get("kind") or "")
        ts_ms = int(ev.get("ts_ms") or 0)
        detail = ev.get("detail") if isinstance(ev.get("detail"), dict) else {}
        if kind == "shared_config":
            state.update_shared_config(detail, now_ms=ts_ms)
        elif kind == "ack_baton":
            state.ack_baton(
                str(detail.get("baton_id") or ev.get("entity_id") or "b1"),
                str(detail.get("title") or "Task"),
                bool(detail.get("done", True)),
                str(detail.get("actor") or "Resident"),
                now_ms=ts_ms,
            )
        elif kind == "claim_appliance":
            state.claim_appliance(
                str(ev.get("entity_id") or "sensor.washer"),
                str(detail.get("appliance_name") or "Appliance"),
                str(detail.get("actor") or "Resident"),
                now_ms=ts_ms,
            )
        elif kind == "comfort_profiles":
            profiles = detail.get("profiles") if isinstance(detail.get("profiles"), list) else []
            state.configure_comfort_profiles(profiles, now_ms=ts_ms)
    return {
        "version": state.data.get("version", 0),
        "shared_config": state.data.get("shared_config", {}),
        "batons": state.data.get("batons", {}),
        "appliance_claims": state.data.get("appliance_claims", {}),
        "comfort_profiles": state.data.get("comfort_profiles", []),
    }


def diff_snapshots(baseline: Any, candidate: Any, path: str = "$") -> list[str]:
    diffs: list[str] = []
    if type(baseline) is not type(candidate):
        diffs.append(f"{path}: type {type(baseline).__name__} != {type(candidate).__name__}")
        return diffs
    if isinstance(baseline, dict):
        keys = sorted(set(baseline.keys()) | set(candidate.keys()))
        for k in keys:
            if k not in baseline:
                diffs.append(f"{path}.{k}: added ({candidate[k]!r})")
            elif k not in candidate:
                diffs.append(f"{path}.{k}: removed ({baseline[k]!r})")
            else:
                diffs.extend(diff_snapshots(baseline[k], candidate[k], f"{path}.{k}"))
    elif isinstance(baseline, list):
        if len(baseline) != len(candidate):
            diffs.append(f"{path}: len {len(baseline)} != {len(candidate)}")
        for idx, (a, b) in enumerate(zip(baseline, candidate)):
            diffs.extend(diff_snapshots(a, b, f"{path}[{idx}]"))
    elif baseline != candidate:
        diffs.append(f"{path}: {baseline!r} != {candidate!r}")
    return diffs


REQUIRED_UI_GOLDENS = (
    "sample_home_light",
    "sample_home_dark",
    "energy_glance_light",
    "energy_proof_tuning_dark",
    "first_week_admin_light",
    "first_week_member_dark_130",
    "command_receipt_tray_light",
    "comfort_and_ownership_dark",
    "bedtime_quiet_light_130",
    "handover_sheet_light",
    "wall_readability_dark_130",
    "tactile_craft_still",
)


def check_ui_goldens(path: pathlib.Path | None = None) -> int:
    golden_path = path or (ROOT / "app/src/test/resources/golden_ui_snapshots.json")
    if not golden_path.exists():
        print(f"ERROR: missing golden UI snapshot file: {golden_path}", file=sys.stderr)
        return 1
    data = json.loads(golden_path.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        print("ERROR: golden_ui_snapshots.json root must be an object", file=sys.stderr)
        return 1
    missing = [k for k in REQUIRED_UI_GOLDENS if k not in data]
    empty = [k for k in REQUIRED_UI_GOLDENS if k in data and (not isinstance(data[k], list) or not data[k])]
    if missing or empty:
        print(f"ERROR: golden UI snapshot issues missing={missing} empty={empty}", file=sys.stderr)
        return 1
    print(f"OK: Verified {len(REQUIRED_UI_GOLDENS)} golden UI snapshots in {golden_path.relative_to(ROOT)}.")
    return 0


def _self_test() -> int:
    sample = [
        {"ts_ms": 1_000, "kind": "shared_config", "detail": {"home_name": "Oakridge"}},
        {"ts_ms": 2_000, "kind": "ack_baton", "entity_id": "meds", "detail": {"baton_id": "meds", "title": "Meds", "done": True, "actor": "Sam"}},
        {"ts_ms": 3_000, "kind": "claim_appliance", "entity_id": "sensor.washer", "detail": {"appliance_name": "Washer", "actor": "Alex"}},
    ]
    snap_a = replay_events(sample)
    snap_b = replay_events(sample)
    assert diff_snapshots(snap_a, snap_b) == [], "Expected deterministic replay"
    assert snap_a["shared_config"]["home_name"] == "Oakridge"
    assert snap_a["batons"]["meds"]["done_by"] == "Sam"
    assert snap_a["appliance_claims"]["sensor.washer"]["claimed_by"] == "Alex"

    mutated = dict(snap_b, shared_config={"home_name": "Cedar"})
    diffs = diff_snapshots(snap_a, mutated)
    assert any("$.shared_config.home_name" in d for d in diffs), f"Expected diff detection, got {diffs}"
    print(f"OK: Event replay & snapshot diff self-test passed (v={snap_a['version']}, detected {len(diffs)} intentional diff).")
    if (ROOT / "app/src/test/resources/golden_ui_snapshots.json").exists():
        return check_ui_goldens()
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Replay scrubbed House Control events and diff snapshots.")
    parser.add_argument("--self-test", action="store_true", help="Run built-in deterministic replay self-test.")
    parser.add_argument("--check-ui-goldens", action="store_true", help="Verify all 12 golden UI snapshot entries.")
    parser.add_argument("--events", type=pathlib.Path, help="Path to scrubbed events JSON array.")
    parser.add_argument("--baseline", type=pathlib.Path, help="Optional baseline snapshot JSON to diff against.")
    args = parser.parse_args()
    if args.check_ui_goldens:
        return check_ui_goldens()
    if args.self_test:
        return _self_test()
    if not args.events:
        parser.error("--events or --self-test is required")
    events = json.loads(args.events.read_text(encoding="utf-8"))
    snap = replay_events(events)
    if args.baseline:
        base = json.loads(args.baseline.read_text(encoding="utf-8"))
        diffs = diff_snapshots(base, snap)
        if diffs:
            print("Snapshot diffs detected:")
            for d in diffs:
                print(f"  - {d}")
            return 1
        print("OK: Replayed snapshot matches baseline.")
        return 0
    print(json.dumps(snap, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
