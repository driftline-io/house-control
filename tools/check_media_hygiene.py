#!/usr/bin/env python3
"""
Zero-dependency git media hygiene gate:
- Blocks tracked .apk or .aab build artifacts.
- Blocks tracked binary media assets exceeding MAX_MEDIA_BYTES (5 MB).
"""
from __future__ import annotations

import pathlib
import subprocess
import sys

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
BLOCKED_EXTS = {".apk", ".aab"}
MEDIA_EXTS = {
    ".png", ".jpg", ".jpeg", ".gif", ".webp", ".mp4", ".mov", ".webm",
    ".glb", ".gltf", ".ktx", ".bin", ".zip", ".wav", ".mp3", ".m4a",
}
MAX_MEDIA_BYTES = 5 * 1024 * 1024
ALLOWLIST: frozenset[str] = frozenset()


def tracked_files() -> list[str]:
    if not (REPO_ROOT / ".git").exists():
        # Fallback for stripped export directories verified outside git
        return [
            p.relative_to(REPO_ROOT).as_posix()
            for p in sorted(REPO_ROOT.rglob("*"))
            if p.is_file() and ".git" not in p.parts
        ]
    out = subprocess.check_output(["git", "ls-files"], cwd=REPO_ROOT, text=True)
    return [line.strip() for line in out.splitlines() if line.strip()]


def main() -> int:
    violations: list[str] = []
    checked_media = 0
    for rel in tracked_files():
        if rel in ALLOWLIST:
            continue
        p = REPO_ROOT / rel
        if not p.is_file():
            continue
        ext = p.suffix.lower()
        if ext in BLOCKED_EXTS:
            violations.append(f"  BLOCKED_ARTIFACT {rel}")
        elif ext in MEDIA_EXTS:
            checked_media += 1
            size = p.stat().st_size
            if size > MAX_MEDIA_BYTES:
                mb = size / (1024 * 1024)
                violations.append(f"  OVERSIZED_MEDIA  {rel}: {mb:.2f} MB > 5.00 MB limit")
    if violations:
        print(f"ERROR: {len(violations)} media hygiene violation(s):", file=sys.stderr)
        for v in violations:
            print(v, file=sys.stderr)
        return 1
    print(f"OK: Media hygiene passed ({checked_media} binary media files <= 5.00 MB, 0 tracked APKs/AABs).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
