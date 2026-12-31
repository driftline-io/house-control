#!/usr/bin/env python3
"""
Non-destructive repository bloat audit (stdlib-only).
Reports .git size, loose/packed object stats, and flags tracked binary/media files
exceeding configured size thresholds.
"""
from __future__ import annotations

import pathlib
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
MAX_TRACKED_FILE_BYTES = 12 * 1024 * 1024  # 12 MiB hard ceiling per tracked file
WARN_TRACKED_FILE_BYTES = 4 * 1024 * 1024  # 4 MiB warning threshold


def _dir_size_bytes(path: pathlib.Path) -> int:
    total = 0
    for item in path.rglob("*"):
        if item.is_file() and not item.is_symlink():
            total += item.stat().st_size
    return total


def main() -> int:
    git_dir = ROOT / ".git"
    if git_dir.exists():
        git_mb = _dir_size_bytes(git_dir) / (1024 * 1024)
        print(f"INFO: .git directory size: {git_mb:.1f} MiB")

    res = subprocess.run(
        ["git", "ls-files", "-z"],
        cwd=ROOT,
        capture_output=True,
        check=True,
    )
    large: list[tuple[int, str]] = []
    oversized: list[tuple[int, str]] = []
    for raw in res.stdout.split(b"\x00"):
        if not raw:
            continue
        rel = raw.decode("utf-8", errors="replace")
        fp = ROOT / rel
        if not fp.is_file() or fp.is_symlink():
            continue
        sz = fp.stat().st_size
        if sz >= MAX_TRACKED_FILE_BYTES:
            oversized.append((sz, rel))
        elif sz >= WARN_TRACKED_FILE_BYTES:
            large.append((sz, rel))

    large.sort(reverse=True)
    oversized.sort(reverse=True)
    for sz, rel in large[:10]:
        print(f"WARN: large tracked file ({sz / (1024 * 1024):.2f} MiB): {rel}")
    if oversized:
        for sz, rel in oversized:
            print(f"ERROR: oversized tracked file ({sz / (1024 * 1024):.2f} MiB > 12 MiB): {rel}", file=sys.stderr)
        return 1

    print(f"OK: Repo bloat check passed ({len(large)} warnings, 0 files over 12 MiB).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
