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
    "wear/src/main/java/com/houseconsole/wear/ui/WearTheme.kt",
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

    # 7. Wear OS motion parity & HoldToConfirm STILL gate.
    wear_theme = strip_comments((ROOT / "wear/src/main/java/com/houseconsole/wear/ui/WearTheme.kt").read_text(encoding="utf-8"))
    for tok in ("object WearMotion", "enum class WearMotionLevel", "LocalWearMotionLevel"):
        if tok not in wear_theme:
            errors.append(f"WearTheme.kt: missing {tok}")
    wear_hold = strip_comments((ROOT / "wear/src/main/java/com/houseconsole/wear/ui/HoldToConfirm.kt").read_text(encoding="utf-8"))
    if wear_hold.count("if (isStillHold) progress.snapTo(0f)") < 2:
        errors.append("HoldToConfirm.kt: both HoldToConfirmChip and HoldToConfirmCircle must gate reset on isStillHold")
    if "fun rotaryDetent(" not in wear_hold:
        errors.append("HoldToConfirm.kt: WearHaptics must define rotaryDetent")

    # 8. watchOS WatchMotion.swift parity.
    watch_motion_path = ROOT / "ios/HouseWatch/App/WatchMotion.swift"
    if not watch_motion_path.exists():
        errors.append("ios/HouseWatch/App/WatchMotion.swift: missing watchOS motion token file")
    else:
        wm_text = strip_comments(watch_motion_path.read_text(encoding="utf-8"))
        for tok in ("enum WatchMotionLevel", "enum WatchMotion", "rotaryDetent"):
            if tok not in wm_text:
                errors.append(f"WatchMotion.swift: missing {tok}")

    # 9. TV focus nudge STILL gate.
    tv_theme_full = strip_comments(tv_theme.read_text(encoding="utf-8"))
    if "LocalTvFocusDirection" not in tv_theme_full or "if (focused && !isStill) focusDir.x * 2f else 0f" not in tv_theme_full:
        errors.append("TvTheme.kt: TvFocusCard must apply STILL-gated LocalTvFocusDirection 2 dp anticipation nudge")

    # 10. WcCard sun-azimuth rim optics & iOS WakeBloomRingShape animatableData.
    wc_kt = strip_comments((ROOT / "app/src/main/java/com/houseconsole/app/ui/Wc.kt").read_text(encoding="utf-8"))
    if "optics.lightAngleDeg" not in wc_kt or "drawWithContent" not in wc_kt:
        errors.append("Wc.kt: WcCard must render directional optics.lightAngleDeg rim via drawWithContent")
    wc_swift = strip_comments((ROOT / "ios/HouseConsole/Shell/WcComponents.swift").read_text(encoding="utf-8"))
    if "optics.lightAngleDeg" not in wc_swift:
        errors.append("WcComponents.swift: WcCard must render directional optics.lightAngleDeg rim")
    amb_extras = strip_comments((ROOT / "ios/HouseConsole/Shell/AmbientModeExtras.swift").read_text(encoding="utf-8"))
    if "WakeBloomRingShape" not in amb_extras or "var animatableData: CGFloat" not in amb_extras:
        errors.append("AmbientModeExtras.swift: TouchOriginWakeBloomView must animate WakeBloomRingShape via animatableData")

    # 11. Zero raw .spring(response: outside HouseMotion.swift in ios/HouseConsole/.
    raw_spring_re = re.compile(r"\.spring\(\s*response\s*:")
    for sf in sorted((ROOT / "ios/HouseConsole").rglob("*.swift")):
        rel = sf.relative_to(ROOT).as_posix()
        if rel == "ios/HouseConsole/Shell/HouseMotion.swift":
            continue
        if raw_spring_re.search(strip_comments(sf.read_text(encoding="utf-8"))):
            errors.append(f"{rel}: raw .spring(response: ...) found; use HouseMotion tokens")

    if errors:
        print("ERROR: Motion token / STILL compliance violations:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print("OK: Motion token & STILL compliance gate passed (Android, TV, Wear OS, iOS, watchOS).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
