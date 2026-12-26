#!/usr/bin/env python3
"""
Zero-dependency CI secret scanner aligned with .gitleaks.toml.
Scans git-tracked source files for leaked tokens, private keys, API keys, and HA JWTs.
"""
from __future__ import annotations

import pathlib
import re
import subprocess
import sys

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent

ALLOW_PATHS = (
    "shared-contracts/fixtures/",
    "app/src/test/",
    "ios/Packages/HouseCore/Tests/",
    "docs/",
    ".gitleaks.toml",
    "tools/check_secrets.py",
)

RULES = [
    ("github-pat-fine-grained", re.compile(r"github_pat_[A-Za-z0-9_]{22,}")),
    ("github-pat-classic", re.compile(r"gh[pousr]_[A-Za-z0-9]{36,}")),
    ("google-api-key", re.compile(r"AIza[0-9A-Za-z\-_]{35}")),
    ("private-key-block", re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----")),
    ("ha-long-lived-jwt", re.compile(r"eyJ[A-Za-z0-9_-]{20,}\.eyJ[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{20,}")),
]

BINARY_EXTS = {
    ".png", ".jpg", ".jpeg", ".gif", ".webp", ".mp4", ".apk", ".aab",
    ".glb", ".gltf", ".ktx", ".bin", ".zip", ".jar", ".so", ".ttf", ".otf",
    ".keystore", ".jks", ".ico", ".pdf",
}


def tracked_files() -> list[str]:
    out = subprocess.check_output(["git", "ls-files"], cwd=REPO_ROOT, text=True)
    return [line.strip() for line in out.splitlines() if line.strip()]


def main() -> int:
    hits: list[str] = []
    scanned = 0
    for rel in tracked_files():
        if any(rel.startswith(p) for p in ALLOW_PATHS):
            continue
        p = REPO_ROOT / rel
        if not p.is_file() or p.suffix.lower() in BINARY_EXTS:
            continue
        text = p.read_text(encoding="utf-8", errors="ignore")
        scanned += 1
        for rule_id, pat in RULES:
            for m in pat.finditer(text):
                line_no = text.count("\n", 0, m.start()) + 1
                hits.append(f"  [{rule_id}] {rel}:{line_no} (redacted match len={len(m.group(0))})")
    if hits:
        print(f"ERROR: {len(hits)} potential secret(s) detected:", file=sys.stderr)
        for h in hits:
            print(h, file=sys.stderr)
        return 1
    print(f"OK: Secret scan passed ({scanned} text files checked, 0 findings).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
