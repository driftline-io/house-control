#!/usr/bin/env python3
"""Automated cross-platform motion token & STILL-gating compliance check."""
from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

DUPLICATE_EASE_RE = re.compile(r"CubicBezierEasing\(\s*0\.22f\s*,\s*1f\s*,\s*0\.36f\s*,\s*1f\s*\)")
ALLOWED_EASE_FILES = {
    "app/src/main/java/com/houseconsole/app/ui/Motion.kt",
    "tv/src/main/java/com/houseconsole/tv/ui/TvTheme.kt",
}


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return "\n".join(line.split("//", 1)[0] for line in text.splitlines())


def extract_block(text: str, marker: str, max_chars: int = 3500) -> str:
    idx = text.find(marker)
    if idx < 0:
        return ""
    return text[idx : idx + max_chars]


def main() -> int:
    errors: list[str] = []

    # 1. No duplicated primary ease-out curve outside canonical token files.
    for mod in ("core-transport", "feature-lights", "feature-energy", "feature-climate", "app", "tv", "wear"):
        src_dir = ROOT / mod / "src" / "main" / "java"
        if not src_dir.exists():
            continue
        for kt in sorted(src_dir.rglob("*.kt")):
            rel = kt.relative_to(ROOT).as_posix()
            if rel in ALLOWED_EASE_FILES:
                continue
            if DUPLICATE_EASE_RE.search(strip_comments(kt.read_text(encoding="utf-8"))):
                errors.append(f"{rel}: duplicates CubicBezierEasing(0.22f, 1f, 0.36f, 1f); use Motion.EaseOut / TvMotion.EaseOut")

    # 2. Event-only pulse sweep (no infinite loops in HousePulseEdgeAura / HousePulseEdgeAuraView).
    arc_path = ROOT / "app/src/main/java/com/houseconsole/app/ui/MagicHomeArcAndThrowUi.kt"
    pulse_android = extract_block(strip_comments(arc_path.read_text(encoding="utf-8")), "fun HousePulseEdgeAura(")
    if not pulse_android:
        errors.append("MagicHomeArcAndThrowUi.kt: HousePulseEdgeAura not found")
    elif "rememberInfiniteTransition" in pulse_android or "infiniteRepeatable" in pulse_android:
        errors.append("MagicHomeArcAndThrowUi.kt: HousePulseEdgeAura must not use infinite breathing")

    shell_swift = ROOT / "ios/HouseConsole/Shell/ConsoleShell.swift"
    shell_text = strip_comments(shell_swift.read_text(encoding="utf-8"))
    pulse_ios = extract_block(shell_text, "private struct HousePulseEdgeAuraView:")
    if not pulse_ios:
        errors.append("ConsoleShell.swift: HousePulseEdgeAuraView not found")
    elif "repeatForever" in pulse_ios:
        errors.append("ConsoleShell.swift: HousePulseEdgeAuraView must not use repeatForever")

    # 3. TvHoldToConfirmCard corner radii & STILL-gated reset.
    tv_theme = ROOT / "tv/src/main/java/com/houseconsole/tv/ui/TvTheme.kt"
    tv_hold = extract_block(strip_comments(tv_theme.read_text(encoding="utf-8")), "fun TvHoldToConfirmCard(")
    if "20.dp.toPx()" in tv_hold or "18.dp.toPx()" in tv_hold:
        errors.append("TvTheme.kt: TvHoldToConfirmCard must derive sweep radii from shape instead of hardcoded 20.dp/18.dp")
    if "if (isStillHold) progress.snapTo(0f)" not in tv_hold:
        errors.append("TvTheme.kt: TvHoldToConfirmCard must gate release reset on isStillHold")

    # 4. MediaLibraryAndLyrics STILL scroll gate.
    lyrics_kt = strip_comments((ROOT / "app/src/main/java/com/houseconsole/app/ui/MediaLibraryAndLyrics.kt").read_text(encoding="utf-8"))
    if "animateScrollToItem" in lyrics_kt and "if (isStillLyrics) listState.scrollToItem" not in lyrics_kt:
        errors.append("MediaLibraryAndLyrics.kt: animateScrollToItem must be gated by isStillLyrics with scrollToItem fallback")

    # 5. AmbientNowPlayingView STILL transition gates.
    np_kt = strip_comments((ROOT / "app/src/main/java/com/houseconsole/app/ui/ambient/AmbientNowPlayingView.kt").read_text(encoding="utf-8"))
    if np_kt.count("if (isStill) EnterTransition.None togetherWith ExitTransition.None") < 2:
        errors.append("AmbientNowPlayingView.kt: both art_swap and track_meta must return None transitions in STILL")

    # 6. ConsoleShell.swift raw banner spring replaced by HouseMotion token.
    if ".spring(response: 0.3, dampingFraction: 0.84)" in shell_text:
        errors.append("ConsoleShell.swift: replace raw .spring(response: 0.3, dampingFraction: 0.84) with HouseMotion.springFocus")

    if errors:
        print("ERROR: Motion token / STILL compliance violations:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print("OK: Motion token & STILL compliance gate passed (Android, TV, iOS).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
