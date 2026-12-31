#!/usr/bin/env python3
"""
Unified preflight verification gate run by CI and release.sh.
Verifies VERSION sync, Python compilation, static gates, contracts, replay self-test,
live HA WebSocket protocol check, and all Home Assistant unit tests.
"""
from __future__ import annotations

import json
import pathlib
import py_compile
import re
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent


def check_version_sync() -> None:
    version_file = ROOT / "VERSION"
    if not version_file.exists():
        raise RuntimeError("Missing root VERSION file")
    version = version_file.read_text(encoding="utf-8").strip()
    if not re.match(r"^\d+\.\d+\.\d+$", version):
        raise RuntimeError(f"Invalid VERSION format: {version!r}")

    manifest_path = ROOT / "home-assistant" / "custom_components" / "house_control" / "manifest.json"
    manifest_ver = str(json.loads(manifest_path.read_text(encoding="utf-8")).get("version") or "").strip()
    if manifest_ver != version:
        raise RuntimeError(f"Version drift: VERSION={version} vs manifest.json={manifest_ver}")

    proj_path = ROOT / "ios" / "project.yml"
    if proj_path.exists():
        m = re.search(r'MARKETING_VERSION:\s*"([^"]+)"', proj_path.read_text(encoding="utf-8"))
        if not m or m.group(1) != version:
            actual = m.group(1) if m else "<missing>"
            raise RuntimeError(f"Version drift: VERSION={version} vs ios/project.yml={actual}")
    print(f"OK: Version sync verified ({version}).")


def check_python_compile_and_ruff() -> None:
    py_files = sorted((ROOT / "home-assistant" / "custom_components" / "house_control").glob("*.py"))
    py_files += sorted((ROOT / "tools").glob("*.py"))
    for pf in py_files:
        py_compile.compile(str(pf), doraise=True)
    print(f"OK: py_compile passed ({len(py_files)} Python files).")

    ruff = shutil.which("ruff")
    if ruff:
        cmd = [ruff, "check", "home-assistant/custom_components/house_control", "tools"]
        res = subprocess.run(cmd, cwd=ROOT)
        if res.returncode != 0:
            raise RuntimeError("ruff check failed")

    mypy = shutil.which("mypy")
    if mypy:
        cmd = [
            mypy,
            "--config-file",
            "pyproject.toml",
            "home-assistant/custom_components/house_control",
            "tools",
        ]
        res = subprocess.run(cmd, cwd=ROOT)
        if res.returncode != 0:
            raise RuntimeError("mypy check failed")


def run_step(label: str, cmd: list[str]) -> None:
    print(f"\n==> {label}")
    res = subprocess.run(cmd, cwd=ROOT)
    if res.returncode != 0:
        raise RuntimeError(f"Preflight step failed: {label} (exit {res.returncode})")


def main() -> int:
    try:
        check_version_sync()
        check_python_compile_and_ruff()
        py = sys.executable
        run_step("Module reachability", [py, "-B", "tools/check_module_reachability.py"])
        run_step("Polyglot file-size gate", [py, "-B", "tools/check_file_size.py"])
        run_step("Secret scan", [py, "-B", "tools/check_secrets.py"])
        run_step("Media hygiene", [py, "-B", "tools/check_media_hygiene.py"])
        run_step("Repo bloat check", [py, "-B", "tools/check_repo_bloat.py"])
        run_step("Motion token check", [py, "-B", "tools/check_motion_tokens.py"])
        run_step("Contract manifest check", [py, "-B", "tools/generate_contracts.py", "--check"])
        run_step("Contract parity verification", [py, "-B", "tools/verify_contracts.py"])
        run_step("Replay snapshot self-test", [py, "-B", "tools/replay_and_snapshot_diff.py", "--self-test"])
        run_step("HA live protocol check", [py, "-B", "tools/run_ha_live_protocol_check.py"])
        run_step("HA unit tests", [py, "-B", "-m", "unittest", "discover", "-s", "home-assistant/tests", "-v"])
    except Exception as err:
        print(f"\nERROR [preflight]: {err}", file=sys.stderr)
        return 1
    print("\nOK: All preflight gates passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
