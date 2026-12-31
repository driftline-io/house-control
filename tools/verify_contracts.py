#!/usr/bin/env python3
"""
Zero-dependency cross-platform contract verifier.
Validates shared-contracts/fixtures/core_contracts.json against shared-contracts/schema.json
and asserts protocol/capability/section parity across HA Python, Kotlin :core-ha, and Swift HouseCore.
"""
from __future__ import annotations

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SCHEMA_PATH = ROOT / "shared-contracts" / "schema.json"
FIXTURE_PATH = ROOT / "shared-contracts" / "fixtures" / "core_contracts.json"
CONST_PY = ROOT / "home-assistant" / "custom_components" / "house_control" / "const.py"
GEN_PY = ROOT / "home-assistant" / "custom_components" / "house_control" / "_generated_contracts.py"
WS_PY = ROOT / "home-assistant" / "custom_components" / "house_control" / "websocket_api.py"
KT_PROTO = ROOT / "core-ha" / "src" / "main" / "java" / "com" / "houseconsole" / "core" / "ha" / "HouseControlProtocol.kt"
GEN_KT = ROOT / "core-ha" / "src" / "main" / "java" / "com" / "houseconsole" / "core" / "ha" / "GeneratedSharedContracts.kt"
SWIFT_PROTO = ROOT / "ios" / "Packages" / "HouseCore" / "Sources" / "HouseCore" / "HouseControlProtocol.swift"
GEN_SWIFT = ROOT / "ios" / "Packages" / "HouseCore" / "Sources" / "HouseCore" / "GeneratedSharedContracts.swift"


def _extract_const(path: pathlib.Path, pattern: str, label: str) -> str:
    text = path.read_text(encoding="utf-8")
    m = re.search(pattern, text)
    if not m:
        raise ValueError(f"Could not find {label} in {path}")
    return m.group(1)


def _extract_strings_in_block(path: pathlib.Path, start_marker: str, end_marker: str) -> set[str]:
    text = path.read_text(encoding="utf-8")
    s_idx = text.find(start_marker)
    if s_idx < 0:
        raise ValueError(f"Missing start marker {start_marker!r} in {path}")
    e_idx = text.find(end_marker, s_idx + len(start_marker))
    if e_idx < 0:
        raise ValueError(f"Missing end marker {end_marker!r} in {path}")
    block = text[s_idx + len(start_marker):e_idx]
    return set(re.findall(r'"([a-z0-9_]+)"', block))


def main() -> int:
    schema = json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))
    fixture = json.loads(FIXTURE_PATH.read_text(encoding="utf-8"))

    missing_top = [k for k in schema["requiredTopLevelKeys"] if k not in fixture]
    if missing_top:
        print(f"ERROR: Missing top-level keys in core_contracts.json: {missing_top}", file=sys.stderr)
        return 1

    hb = fixture["haBrainContract"]
    missing_hb = [k for k in schema["haBrainContractRequiredKeys"] if k not in hb]
    if missing_hb:
        print(f"ERROR: Missing haBrainContract keys: {missing_hb}", file=sys.stderr)
        return 1

    ca = fixture["charmAmbilightContract"]
    missing_ca = [k for k in schema["charmAmbilightContractRequiredKeys"] if k not in ca]
    if missing_ca:
        print(f"ERROR: Missing charmAmbilightContract keys: {missing_ca}", file=sys.stderr)
        return 1

    # Validate non-empty lists and basic types
    assert isinstance(fixture["fadePresetsSeconds"], list) and all(isinstance(x, int) for x in fixture["fadePresetsSeconds"])
    assert isinstance(fixture["unitConversion"], list) and len(fixture["unitConversion"]) >= 3
    assert isinstance(fixture["moduleVisibility"]["candidateTabs"], list)
    assert isinstance(fixture["alarmCountdown"], list) and len(fixture["alarmCountdown"]) >= 3
    assert isinstance(fixture["virtualPowerCost"], list) and len(fixture["virtualPowerCost"]) >= 2
    assert isinstance(fixture["rtcLocalHostChecks"], list) and len(fixture["rtcLocalHostChecks"]) >= 4

    # Cross-check protocol semver across Python, Kotlin, Swift, and fixture
    expected_pv = hb["protocolVersion"]
    expected_min = hb["minClientProtocol"]
    py_pv = _extract_const(CONST_PY, r'PROTOCOL_VERSION\s*=\s*"([^"]+)"', "PROTOCOL_VERSION")
    py_min = _extract_const(CONST_PY, r'MIN_CLIENT_PROTOCOL\s*=\s*"([^"]+)"', "MIN_CLIENT_PROTOCOL")
    kt_pv = _extract_const(KT_PROTO, r'const val PROTOCOL_VERSION\s*=\s*"([^"]+)"', "PROTOCOL_VERSION")
    kt_min = _extract_const(KT_PROTO, r'const val MIN_CLIENT_PROTOCOL\s*=\s*"([^"]+)"', "MIN_CLIENT_PROTOCOL")
    sw_pv = _extract_const(SWIFT_PROTO, r'public static let protocolVersion\s*=\s*"([^"]+)"', "protocolVersion")
    sw_min = _extract_const(SWIFT_PROTO, r'public static let minClientProtocol\s*=\s*"([^"]+)"', "minClientProtocol")

    if len({expected_pv, py_pv, kt_pv, sw_pv}) != 1:
        print(f"ERROR: protocolVersion drift: fixture={expected_pv} py={py_pv} kt={kt_pv} swift={sw_pv}", file=sys.stderr)
        return 1
    if len({expected_min, py_min, kt_min, sw_min}) != 1:
        print(f"ERROR: minClientProtocol drift: fixture={expected_min} py={py_min} kt={kt_min} swift={sw_min}", file=sys.stderr)
        return 1

    # Cross-check capabilities & trackedSections across Python, Swift, and fixture
    caps = set(hb["capabilities"])
    secs = set(hb["trackedSections"])
    py_caps = _extract_strings_in_block(WS_PY, '"capabilities": [', "]")
    sw_caps = _extract_strings_in_block(SWIFT_PROTO, "public static let expectedCapabilities: Set<String> = [", "]")
    sw_secs = _extract_strings_in_block(SWIFT_PROTO, "public static let trackedSections: Set<String> = [", "]")
    kt_secs = _extract_strings_in_block(KT_PROTO, "val TRACKED_SECTIONS = setOf(", ")")

    for label, actual, want in (
        ("ws_ping capabilities", py_caps, caps),
        ("Swift expectedCapabilities", sw_caps, caps),
        ("Swift trackedSections", sw_secs, secs),
        ("Kotlin TRACKED_SECTIONS", kt_secs, secs),
    ):
        if actual != want:
            print(f"ERROR: {label} mismatch. missing={sorted(want - actual)} extra={sorted(actual - want)}", file=sys.stderr)
            return 1

    print(
        f"OK: Contracts verified (protocol={expected_pv}, min={expected_min}, "
        f"{len(caps)} capabilities, {len(secs)} trackedSections, {len(schema['requiredTopLevelKeys'])} sections)."
    )

    from generate_contracts import check_manifest

    manifest_ok, manifest_msg = check_manifest(ROOT)
    if not manifest_ok:
        print(f"ERROR: {manifest_msg}", file=sys.stderr)
        return 1

    # Explicitly cross-verify generated typed DTO/constant targets match fixture & manifest
    manifest = json.loads((ROOT / "shared-contracts" / "generated" / "contract_manifest.json").read_text(encoding="utf-8"))
    gen_checks = (
        ("generated Python PROTOCOL_VERSION", _extract_const(GEN_PY, r'PROTOCOL_VERSION:\s*str\s*=\s*"([^"]+)"', "PROTOCOL_VERSION"), expected_pv),
        ("generated Python MIN_CLIENT_PROTOCOL", _extract_const(GEN_PY, r'MIN_CLIENT_PROTOCOL:\s*str\s*=\s*"([^"]+)"', "MIN_CLIENT_PROTOCOL"), expected_min),
        ("generated Python sha256", _extract_const(GEN_PY, r'CORE_CONTRACTS_SHA256:\s*str\s*=\s*"([^"]+)"', "CORE_CONTRACTS_SHA256"), manifest["coreContractsSha256"]),
        ("generated Kotlin PROTOCOL_VERSION", _extract_const(GEN_KT, r'const val PROTOCOL_VERSION:\s*String\s*=\s*"([^"]+)"', "PROTOCOL_VERSION"), expected_pv),
        ("generated Kotlin MIN_CLIENT_PROTOCOL", _extract_const(GEN_KT, r'const val MIN_CLIENT_PROTOCOL:\s*String\s*=\s*"([^"]+)"', "MIN_CLIENT_PROTOCOL"), expected_min),
        ("generated Kotlin sha256", _extract_const(GEN_KT, r'const val CORE_CONTRACTS_SHA256:\s*String\s*=\s*"([^"]+)"', "CORE_CONTRACTS_SHA256"), manifest["coreContractsSha256"]),
        ("generated Swift protocolVersion", _extract_const(GEN_SWIFT, r'public static let protocolVersion:\s*String\s*=\s*"([^"]+)"', "protocolVersion"), expected_pv),
        ("generated Swift minClientProtocol", _extract_const(GEN_SWIFT, r'public static let minClientProtocol:\s*String\s*=\s*"([^"]+)"', "minClientProtocol"), expected_min),
        ("generated Swift sha256", _extract_const(GEN_SWIFT, r'public static let coreContractsSha256:\s*String\s*=\s*"([^"]+)"', "coreContractsSha256"), manifest["coreContractsSha256"]),
    )
    for label, actual_val, want_val in gen_checks:
        if actual_val != want_val:
            print(f"ERROR: {label} mismatch: actual={actual_val} want={want_val}", file=sys.stderr)
            return 1

    gen_set_checks = (
        ("generated Python CAPABILITIES", _extract_strings_in_block(GEN_PY, "CAPABILITIES: tuple[str, ...] = (", ")"), caps),
        ("generated Python TRACKED_SECTIONS", _extract_strings_in_block(GEN_PY, "TRACKED_SECTIONS: frozenset[str] = frozenset({", "})"), secs),
        ("generated Kotlin CAPABILITIES", _extract_strings_in_block(GEN_KT, "val CAPABILITIES: Set<String> = setOf(", ")"), caps),
        ("generated Kotlin TRACKED_SECTIONS", _extract_strings_in_block(GEN_KT, "val TRACKED_SECTIONS: Set<String> = setOf(", ")"), secs),
        ("generated Swift capabilities", _extract_strings_in_block(GEN_SWIFT, "public static let capabilities: Set<String> = [", "]"), caps),
        ("generated Swift trackedSections", _extract_strings_in_block(GEN_SWIFT, "public static let trackedSections: Set<String> = [", "]"), secs),
    )
    for label, actual_set, want_set in gen_set_checks:
        if actual_set != want_set:
            print(f"ERROR: {label} mismatch. missing={sorted(want_set - actual_set)} extra={sorted(actual_set - want_set)}", file=sys.stderr)
            return 1

    print(manifest_msg)
    return 0


if __name__ == "__main__":
    sys.exit(main())
