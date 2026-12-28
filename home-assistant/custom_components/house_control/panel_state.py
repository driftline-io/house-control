"""Pure wall-panel darkness hysteresis, night-window gating, mode & HA restart settle rules."""

from __future__ import annotations

from datetime import time
import math
import re
from typing import Any

PANEL_MODES = ("day", "evening", "night")
PANEL_OPTION_KEYS = frozenset({"photos_at_night", "knock_at_night", "reload_after_restart"})
_SLUG_CLEAN_RE = re.compile(r"[^a-z0-9]+")


def sanitize_panel_slug(raw: Any) -> str:
    cleaned = _SLUG_CLEAN_RE.sub("_", str(raw or "").strip().lower()).strip("_")[:32]
    return cleaned or "tablet"


def band_for(now: time, day_start: time, evening_start: time) -> str:
    """Return 'day' or 'evening' from local clock time."""
    if day_start <= evening_start:
        return "day" if day_start <= now < evening_start else "evening"
    return "day" if (now >= day_start or now < evening_start) else "evening"


def next_dark(
    was_dark: bool,
    lux: float | None,
    enter_below: float,
    exit_above: float,
    bright_for_sec: float | None,
    exit_hold_sec: float,
) -> bool:
    """Evaluate room darkness with hysteresis and an exit hold timer."""
    if lux is None or not math.isfinite(lux) or lux < 0.0:
        return was_dark
    if lux <= enter_below:
        return True
    if was_dark and lux >= exit_above:
        return not (bright_for_sec is not None and bright_for_sec >= exit_hold_sec)
    return was_dark


def night_allowed(
    now: time,
    not_before: time | None,
    ends_by: time | None,
    day_start: time,
    evening_start: time,
) -> bool:
    """Return whether night mode is allowed right now (unset window = always allowed)."""
    if not_before is None and ends_by is None:
        return True
    block_start = ends_by if ends_by is not None else day_start
    block_end = not_before if not_before is not None else evening_start
    if block_start <= block_end:
        in_block = block_start <= now < block_end
    else:
        in_block = now >= block_start or now < block_end
    return not in_block


def next_mode(
    band: str,
    night_enabled: bool,
    is_night_allowed: bool,
    was_night: bool,
    dark: bool,
    untouched_for_sec: float,
    untouched_wait_sec: float,
    house_night: bool,
) -> str:
    """Resolve 'day', 'evening', or 'night' panel mode."""
    if not night_enabled or not is_night_allowed:
        return band
    if was_night:
        return "night" if (dark or house_night) else band
    if house_night:
        return "night"
    if dark and untouched_for_sec >= untouched_wait_sec:
        return "night"
    return band


def should_settle_reload(
    enabled: bool,
    already_reloaded: bool,
    since_start_sec: float | None,
    connected: bool,
    connected_for_sec: float,
    touched: bool,
    settle_after_start_sec: float = 60.0,
    settle_after_connect_sec: float = 10.0,
) -> bool:
    """Return True once per HA start after boot + connect settle windows while untouched."""
    return bool(
        enabled
        and not already_reloaded
        and since_start_sec is not None
        and since_start_sec >= settle_after_start_sec
        and connected
        and connected_for_sec >= settle_after_connect_sec
        and not touched
    )


def normalize_panel_report(
    raw: dict[str, Any],
    now_ms: int,
    existing: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Validate and bound a wall-panel telemetry/config report for Device entities."""
    prev = dict(existing or {})
    slug = sanitize_panel_slug(raw.get("slug") or raw.get("name"))
    name = str(raw.get("name") or prev.get("name") or slug).strip()[:64] or slug
    mode_raw = str(raw.get("mode") or prev.get("mode") or "day").strip().lower()
    mode = mode_raw if mode_raw in PANEL_MODES else "day"

    def _opt_float(key: str, prev_val: Any = None, lo: float = -100.0, hi: float = 200000.0) -> float | None:
        val = raw.get(key)
        if val is None:
            return prev_val if isinstance(prev_val, (int, float)) else None
        try:
            f = float(val)
        except (TypeError, ValueError):
            return None
        if not math.isfinite(f):
            return None
        return max(lo, min(hi, round(f, 2)))

    def _opt_int(key: str, prev_val: Any = None, lo: int = 0, hi: int = 100) -> int | None:
        val = raw.get(key)
        if val is None:
            return int(prev_val) if isinstance(prev_val, (int, float)) else None
        try:
            i = int(round(float(val)))
        except (TypeError, ValueError):
            return None
        return max(lo, min(hi, i))

    def _opt_bool(key: str, default_val: bool) -> bool:
        if key in raw and raw[key] is not None:
            return bool(raw[key])
        if key in prev and prev[key] is not None:
            return bool(prev[key])
        return default_val

    return {
        "slug": slug,
        "name": name,
        "mode": mode,
        "dark": bool(raw.get("dark", prev.get("dark", False))),
        "lux": _opt_float("lux", prev.get("lux"), 0.0, 200000.0),
        "motion": _opt_bool("motion", False),
        "face": _opt_bool("face", False),
        "screen": _opt_bool("screen", True),
        "battery_pct": _opt_int("battery_pct", prev.get("battery_pct"), 0, 100),
        "battery_temp_c": _opt_float("battery_temp_c", prev.get("battery_temp_c"), -40.0, 120.0),
        "photos_at_night": _opt_bool("photos_at_night", False),
        "knock_at_night": _opt_bool("knock_at_night", False),
        "reload_after_restart": _opt_bool("reload_after_restart", True),
        "updated_at_ms": int(now_ms),
    }


def _percentile(sorted_vals: list[float], pct: float) -> float:
    if not sorted_vals:
        return 0.0
    if len(sorted_vals) == 1:
        return sorted_vals[0]
    pos = (len(sorted_vals) - 1) * max(0.0, min(1.0, pct))
    lo = int(math.floor(pos))
    hi = min(len(sorted_vals) - 1, lo + 1)
    frac = pos - lo
    return sorted_vals[lo] * (1.0 - frac) + sorted_vals[hi] * frac


def _round_lux(val: float) -> float:
    if val <= 10.0:
        return round(val * 2.0) / 2.0
    return float(int(round(val)))


def calibrate_lux_thresholds(samples: list[float]) -> dict[str, Any]:
    """Compute dark enter/exit lux thresholds from 7-day ambient light sensor history."""
    clean = sorted(float(x) for x in samples if isinstance(x, (int, float)) and math.isfinite(float(x)) and 0.0 <= float(x) <= 200000.0)
    if len(clean) < 6:
        return {
            "ok": False,
            "sample_count": len(clean),
            "reason": "insufficient_history",
            "summary": f"Need at least 6 valid lux readings in the last 7 days (found {len(clean)}).",
        }
    dark_floor = _percentile(clean, 0.12)
    median_lux = _percentile(clean, 0.50)
    bright_peak = _percentile(clean, 0.75)
    raw_enter = max(1.5, min(80.0, dark_floor + max(1.5, (bright_peak - dark_floor) * 0.14)))
    enter_lux = max(1.5, _round_lux(raw_enter))
    raw_exit = max(enter_lux * 2.0, enter_lux + 3.0)
    if bright_peak > enter_lux + 6.0:
        raw_exit = min(raw_exit, max(enter_lux + 4.0, bright_peak * 0.85))
    exit_lux = max(enter_lux + 3.0, _round_lux(raw_exit))
    return {
        "ok": True,
        "sample_count": len(clean),
        "min_lux": round(clean[0], 1),
        "median_lux": round(median_lux, 1),
        "p75_lux": round(bright_peak, 1),
        "enter_below_lux": enter_lux,
        "exit_above_lux": exit_lux,
        "summary": (
            f"{len(clean)} readings · dark <= {enter_lux:g} lx, bright >= {exit_lux:g} lx "
            f"(floor {dark_floor:.1f} lx, median {median_lux:.1f} lx)"
        ),
    }
