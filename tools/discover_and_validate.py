#!/usr/bin/env python3
"""
House Control — Home Assistant Auto-Discover & Config Validator CLI (Paddock-inspired).

Usage:
  python3 tools/discover_and_validate.py discover --url http://homeassistant.local:8123 --token $HA_TOKEN --out draft-config.json
  python3 tools/discover_and_validate.py check --url http://homeassistant.local:8123 --token $HA_TOKEN --config draft-config.json
"""

import argparse
import json
import sys
import urllib.request
from pathlib import Path


def fetch_states(base_url: str, token: str) -> list[dict]:
    url = base_url.rstrip("/") + "/api/states"
    req = urllib.request.Request(
        url,
        headers={"Authorization": f"Bearer {token}", "Accept": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.load(resp)


def build_draft_config(states: list[dict]) -> dict:
    by_domain: dict[str, list[str]] = {}
    for st in states:
        eid = st.get("entity_id", "")
        if "." not in eid:
            continue
        domain = eid.split(".", 1)[0]
        by_domain.setdefault(domain, []).append(eid)

    def first_matching(domain: str, keywords: tuple[str, ...] = ()) -> str:
        items = by_domain.get(domain, [])
        if not keywords:
            return items[0] if items else ""
        for eid in items:
            if any(k in eid.lower() for k in keywords):
                return eid
        return items[0] if items else ""

    return {
        "homeName": "My Home",
        "discoveredCounts": {k: len(v) for k, v in sorted(by_domain.items())},
        "entities": {
            "doorbellCamera": first_matching("camera", ("doorbell", "front", "porch")),
            "doorbellTrigger": first_matching("binary_sensor", ("doorbell", "ring", "chime")),
            "weatherEntity": first_matching("weather"),
            "solarPower": first_matching("sensor", ("solar", "pv")),
            "batterySoc": first_matching("sensor", ("battery_soc", "battery_level", "soc")),
            "gridImport": first_matching("sensor", ("grid_import", "grid_power")),
            "alarmPanel": first_matching("alarm_control_panel"),
            "vacuumEntity": first_matching("vacuum"),
            "rainCovers": sorted(by_domain.get("cover", []))[:8],
            "preconditionClimates": sorted(by_domain.get("climate", []))[:4],
        },
    }


def collect_entity_ids(obj, out: set[str]):
    if isinstance(obj, str):
        if "." in obj and not obj.startswith(("http://", "https://")) and " " not in obj:
            prefix = obj.split(".", 1)[0]
            if prefix.islower() and prefix.replace("_", "").isalpha():
                out.add(obj)
    elif isinstance(obj, list):
        for item in obj:
            collect_entity_ids(item, out)
    elif isinstance(obj, dict):
        for v in obj.values():
            collect_entity_ids(v, out)


def validate_config(config: dict, states: list[dict]) -> tuple[list[str], list[str]]:
    live = {s.get("entity_id") for s in states if s.get("entity_id")}
    referenced: set[str] = set()
    collect_entity_ids(config.get("entities", config), referenced)
    found = sorted(e for e in referenced if e in live)
    missing = sorted(e for e in referenced if e not in live)
    return found, missing


def main() -> int:
    parser = argparse.ArgumentParser(description="House Control HA discover & config validator")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_disc = sub.add_parser("discover", help="Draft a starter config JSON from live HA entities")
    p_disc.add_argument("--url", required=True)
    p_disc.add_argument("--token", required=True)
    p_disc.add_argument("--out", default="draft-config.json")

    p_chk = sub.add_parser("check", help="Validate referenced entity IDs against live HA")
    p_chk.add_argument("--url", required=True)
    p_chk.add_argument("--token", required=True)
    p_chk.add_argument("--config", required=True)

    args = parser.parse_args()
    states = fetch_states(args.url, args.token)

    if args.cmd == "discover":
        draft = build_draft_config(states)
        Path(args.out).write_text(json.dumps(draft, indent=2) + "\n")
        print(f"Wrote starter config with {len(states)} scanned entities -> {args.out}")
        return 0

    cfg = json.loads(Path(args.config).read_text())
    found, missing = validate_config(cfg, states)
    print(f"Validated {len(found) + len(missing)} referenced entities: {len(found)} OK, {len(missing)} missing.")
    for m in missing:
        print(f"  MISSING: {m}")
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
