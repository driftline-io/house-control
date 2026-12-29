#!/usr/bin/env python3
"""
Deterministic contract manifest generator and verifier (stdlib-only).
Reads shared-contracts/schema.json and shared-contracts/fixtures/core_contracts.json
and writes/checks shared-contracts/generated/contract_manifest.json.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SCHEMA_PATH = ROOT / "shared-contracts" / "schema.json"
FIXTURE_PATH = ROOT / "shared-contracts" / "fixtures" / "core_contracts.json"
MANIFEST_PATH = ROOT / "shared-contracts" / "generated" / "contract_manifest.json"


def build_manifest(root: pathlib.Path = ROOT) -> dict:
    schema_path = root / "shared-contracts" / "schema.json"
    fixture_path = root / "shared-contracts" / "fixtures" / "core_contracts.json"
    schema = json.loads(schema_path.read_text(encoding="utf-8"))
    fixture_bytes = fixture_path.read_bytes()
    fixture = json.loads(fixture_bytes.decode("utf-8"))

    missing_top = [k for k in schema["requiredTopLevelKeys"] if k not in fixture]
    if missing_top:
        raise ValueError(f"Missing top-level keys in core_contracts.json: {missing_top}")

    hb = fixture["haBrainContract"]
    missing_hb = [k for k in schema["haBrainContractRequiredKeys"] if k not in hb]
    if missing_hb:
        raise ValueError(f"Missing haBrainContract keys: {missing_hb}")

    ca = fixture["charmAmbilightContract"]
    missing_ca = [k for k in schema["charmAmbilightContractRequiredKeys"] if k not in ca]
    if missing_ca:
        raise ValueError(f"Missing charmAmbilightContract keys: {missing_ca}")

    fixture_sha256 = hashlib.sha256(fixture_bytes).hexdigest()
    return {
        "allowedPromiseDomains": sorted(hb["allowedPromiseDomains"]),
        "blockedPromiseDomains": sorted(hb["blockedPromiseDomains"]),
        "capabilities": sorted(hb["capabilities"]),
        "coreContractsSha256": fixture_sha256,
        "fadePresetsSeconds": list(fixture["fadePresetsSeconds"]),
        "minClientProtocol": hb["minClientProtocol"],
        "protocolVersion": hb["protocolVersion"],
        "trackedSections": sorted(hb["trackedSections"]),
        "tvCapabilities": sorted(ca["tvCapabilities"]),
    }


def render_manifest(manifest: dict) -> str:
    return json.dumps(manifest, indent=2, sort_keys=True) + "\n"


def check_manifest(root: pathlib.Path = ROOT) -> tuple[bool, str]:
    manifest_path = root / "shared-contracts" / "generated" / "contract_manifest.json"
    expected_text = render_manifest(build_manifest(root))
    if not manifest_path.exists():
        return False, f"Missing generated manifest: {manifest_path.relative_to(root)} (run tools/generate_contracts.py --write)"
    actual_text = manifest_path.read_text(encoding="utf-8")
    if actual_text != expected_text:
        expected_obj = json.loads(expected_text)
        actual_obj = json.loads(actual_text) if actual_text.strip() else {}
        changed_keys = sorted(k for k in set(expected_obj) | set(actual_obj) if expected_obj.get(k) != actual_obj.get(k))
        return False, f"Contract manifest out of date ({changed_keys}); run tools/generate_contracts.py --write"
    return True, f"OK: Contract manifest matches ({manifest_path.relative_to(root)})."


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate or verify shared contract manifest.")
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--write", action="store_true", help="Write canonical contract_manifest.json")
    group.add_argument("--check", action="store_true", help="Verify contract_manifest.json is up to date")
    args = parser.parse_args()

    if args.write:
        manifest = build_manifest(ROOT)
        MANIFEST_PATH.parent.mkdir(parents=True, exist_ok=True)
        MANIFEST_PATH.write_text(render_manifest(manifest), encoding="utf-8")
        print(f"OK: Wrote {MANIFEST_PATH.relative_to(ROOT)} (sha256={manifest['coreContractsSha256'][:12]}).")
        return 0

    ok, msg = check_manifest(ROOT)
    if not ok:
        print(f"ERROR: {msg}", file=sys.stderr)
        return 1
    print(msg)
    return 0


if __name__ == "__main__":
    sys.exit(main())
