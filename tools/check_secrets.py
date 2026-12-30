#!/usr/bin/env python3
"""
Zero-dependency CI secret scanner aligned with .gitleaks.toml.
Scans git-tracked source files for leaked tokens, private keys, API keys, HA JWTs,
and native House Control tokens (Magic Pass hc1., Sentinel hcsec_, pairing deep links).
"""
from __future__ import annotations

import pathlib
import re
import subprocess
import sys

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent

ALLOW_PATHS = (
    ".gitleaks.toml",
    "tools/check_secrets.py",
)

NATIVE_ALLOW_PREFIXES = (
    "home-assistant/tests/",
    "app/src/test/",
    "core-ha/src/test/",
    "ios/Packages/HouseCore/Tests/",
    "shared-contracts/fixtures/",
    "docs/",
)

RULES = [
    ("github-pat-fine-grained", re.compile(r"github_pat_[A-Za-z0-9_]{22,}"), False),
    ("github-pat-classic", re.compile(r"gh[pousr]_[A-Za-z0-9]{36,}"), False),
    ("google-api-key", re.compile(r"AIza[0-9A-Za-z\-_]{35}"), False),
    ("private-key-block", re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----"), False),
    ("ha-long-lived-jwt", re.compile(r"eyJ[A-Za-z0-9_-]{20,}\.eyJ[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{20,}"), False),
    ("hc-magic-pass-token", re.compile(r"hc1\.[A-Za-z0-9_-]{16,}\.[A-Za-z0-9_-]{32,}"), True),
    ("hc-secret-token", re.compile(r"hcsec_[A-Za-z0-9_-]{24,}"), True),
    ("hc-pairing-deep-link", re.compile(r"""housecontrol://pair\?[^"'\s]*code=[A-Za-z0-9_-]{24,}"""), True),
]

BINARY_EXTS = {
    ".png", ".jpg", ".jpeg", ".gif", ".webp", ".mp4", ".apk", ".aab",
    ".glb", ".gltf", ".ktx", ".bin", ".zip", ".jar", ".so", ".ttf", ".otf",
    ".keystore", ".jks", ".ico", ".pdf",
}


def tracked_files() -> list[str]:
    if not (REPO_ROOT / ".git").exists():
        return [
            p.relative_to(REPO_ROOT).as_posix()
            for p in sorted(REPO_ROOT.rglob("*"))
            if p.is_file() and ".git" not in p.parts
        ]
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
        is_native_allowed = any(rel.startswith(pref) for pref in NATIVE_ALLOW_PREFIXES)
        text = p.read_text(encoding="utf-8", errors="ignore")
        scanned += 1
        for rule_id, pat, skip_in_tests in RULES:
            if skip_in_tests and is_native_allowed:
                continue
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
