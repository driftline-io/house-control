"""Pure-Python lighting schedule, perceptual smooth-fade, brightness/colour rescue,
conflict-ring (`0..10079`), capability-routing, and vacation-jitter engine (#1–#7).

Zero Home Assistant imports so unit tests run directly with `python3 -B -m unittest`.
"""

from __future__ import annotations

from dataclasses import dataclass
import datetime as _dt
import hashlib
import math
from typing import Any

FEATURE_TRANSITION_BIT = 32
MINUTES_PER_DAY = 1440
MINUTES_PER_WEEK = 10080
MIN_OFF_DWELL_MS = 5000
MAX_SUN_OFFSET_MIN = 180
OVERRIDE_BRI_TOLERANCE_PCT = 15
OVERRIDE_KELVIN_TOLERANCE = 250
OVERRIDE_HS_TOLERANCE_DEG = 15.0

EXPLICIT_LIGHT_SERVICE_KEYS: frozenset[str] = frozenset(
    {
        "brightness",
        "brightness_pct",
        "brightness_step",
        "brightness_step_pct",
        "color_temp",
        "color_temp_kelvin",
        "kelvin",
        "rgb_color",
        "rgbw_color",
        "rgbww_color",
        "hs_color",
        "xy_color",
        "white",
        "color_name",
        "effect",
        "profile",
    }
)


def clamp_int(value: Any, lo: int, hi: int, default: int) -> int:
    try:
        v = int(round(float(value)))
    except (TypeError, ValueError):
        return default
    return max(lo, min(hi, v))


def normalize_time_spec(raw: Any, *, default_hour: int = 19, default_min: int = 0) -> dict[str, Any]:
    if not isinstance(raw, dict):
        raw = {}
    kind = str(raw.get("kind") or "FIXED").upper()
    if kind not in ("FIXED", "SUNRISE", "SUNSET"):
        kind = "FIXED"
    nb = raw.get("notBeforeMinutes") if "notBeforeMinutes" in raw else raw.get("not_before_minutes")
    na = raw.get("notAfterMinutes") if "notAfterMinutes" in raw else raw.get("not_after_minutes")
    nb_i = clamp_int(nb, 0, MINUTES_PER_DAY - 1, -1) if nb is not None else None
    na_i = clamp_int(na, 0, MINUTES_PER_DAY - 1, -1) if na is not None else None
    return {
        "kind": kind,
        "hour": clamp_int(raw.get("hour"), 0, 23, default_hour),
        "minute": clamp_int(raw.get("minute"), 0, 59, default_min),
        "sun_offset_min": clamp_int(
            raw.get("sunOffsetMin") if "sunOffsetMin" in raw else raw.get("sun_offset_min"),
            -MAX_SUN_OFFSET_MIN,
            MAX_SUN_OFFSET_MIN,
            0,
        ),
        "not_before_minutes": nb_i if (nb_i is not None and nb_i >= 0) else None,
        "not_after_minutes": na_i if (na_i is not None and na_i >= 0) else None,
    }


def normalize_light_schedule(raw: Any) -> dict[str, Any]:
    if not isinstance(raw, dict):
        raise ValueError("Light schedule must be an object")
    sid = str(raw.get("id") or "").strip()[:64]
    if not sid:
        raise ValueError("Light schedule missing id")
    name = str(raw.get("name") or sid).strip()[:96]
    trans_raw = raw.get("transition") if isinstance(raw.get("transition"), dict) else {}
    smooth = bool(trans_raw.get("smooth", False))
    dur_sec = clamp_int(
        trans_raw.get("durationSec") if "durationSec" in trans_raw else trans_raw.get("duration_sec"),
        0,
        3600,
        300 if smooth else 0,
    )
    skip_mode = str(raw.get("skipMode") or raw.get("skip_mode") or "none").lower()
    if skip_mode not in ("none", "cycle", "off_only"):
        skip_mode = "none"
    days_raw = raw.get("days")
    days = (
        sorted({clamp_int(d, 0, 6, 0) for d in days_raw})
        if isinstance(days_raw, list) and days_raw
        else [0, 1, 2, 3, 4, 5, 6]
    )
    auto_off_raw = raw.get("autoOff") if "autoOff" in raw else raw.get("auto_off")
    auto_off = normalize_time_spec(auto_off_raw, default_hour=23, default_min=0) if isinstance(auto_off_raw, dict) else None

    def _str_list(k1: str, k2: str) -> list[str]:
        val = raw.get(k1) if k1 in raw else raw.get(k2)
        if not isinstance(val, list):
            return []
        return [str(x).strip()[:120] for x in val if str(x).strip()][:128]

    ovr_raw = raw.get("overrideNextEpochMin") if "overrideNextEpochMin" in raw else raw.get("override_next_epoch_min")
    ovr_val = int(ovr_raw) if isinstance(ovr_raw, int | float) and int(ovr_raw) > 0 else None

    return {
        "id": sid,
        "name": name,
        "enabled": bool(raw.get("enabled", True)),
        "days": days,
        "start": normalize_time_spec(raw.get("start"), default_hour=19, default_min=0),
        "auto_off": auto_off,
        "floor_ids": _str_list("floorIds", "floor_ids"),
        "area_ids": _str_list("areaIds", "area_ids"),
        "entity_ids": _str_list("entityIds", "entity_ids"),
        "exclude_entity_ids": _str_list("excludeEntityIds", "exclude_entity_ids"),
        "brightness_pct": clamp_int(
            raw.get("brightnessPct") if "brightnessPct" in raw else raw.get("brightness_pct"),
            1,
            100,
            80,
        ),
        "color_temp_kelvin": (
            clamp_int(raw.get("colorTempKelvin") or raw.get("color_temp_kelvin"), 1500, 9000, 3000)
            if (raw.get("colorTempKelvin") or raw.get("color_temp_kelvin")) is not None
            else None
        ),
        "rgb_color": (
            [clamp_int(c, 0, 255, 255) for c in raw["rgbColor"][:3]]
            if isinstance(raw.get("rgbColor"), list) and len(raw["rgbColor"]) >= 3
            else None
        ),
        "transition": {
            "smooth": smooth,
            "duration_sec": max(15, dur_sec) if smooth else 0,
            "gamma_on": float(trans_raw.get("gammaOn") or trans_raw.get("gamma_on") or 1.8),
            "gamma_off": float(trans_raw.get("gammaOff") or trans_raw.get("gamma_off") or 1.6),
        },
        "rescue_enabled": bool(raw.get("rescueEnabled", raw.get("rescue_enabled", True))),
        "skip_mode": skip_mode,
        "override_next_epoch_min": ovr_val,
        "shadow_mode": bool(raw.get("shadowMode", raw.get("shadow_mode", False))),
    }


def resolve_minute_of_day(spec: dict[str, Any], sunrise_min: int = 390, sunset_min: int = 1140) -> int:
    """#4 Resolves fixed or sunrise/sunset (`±180m`) time with optional Not Before/After clamps."""
    kind = str(spec.get("kind") or "FIXED").upper()
    off = clamp_int(spec.get("sun_offset_min", spec.get("sunOffsetMin", 0)), -MAX_SUN_OFFSET_MIN, MAX_SUN_OFFSET_MIN, 0)
    if kind == "SUNRISE":
        raw = sunrise_min + off
    elif kind == "SUNSET":
        raw = sunset_min + off
    else:
        raw = clamp_int(spec.get("hour"), 0, 23, 19) * 60 + clamp_int(spec.get("minute"), 0, 59, 0)
    raw = max(0, min(MINUTES_PER_DAY - 1, raw))
    lo = spec.get("not_before_minutes")
    hi = spec.get("not_after_minutes")
    if lo is not None and hi is not None and int(lo) <= int(hi):
        return max(int(lo), min(int(hi), raw))
    if lo is not None and raw < int(lo):
        raw = int(lo)
    if hi is not None and raw > int(hi):
        raw = int(hi)
    return max(0, min(MINUTES_PER_DAY - 1, raw))


def resolve_daily_window(schedule: dict[str, Any], sunrise_min: int = 390, sunset_min: int = 1140) -> tuple[int, int | None, bool]:
    start = resolve_minute_of_day(schedule.get("start") or {}, sunrise_min, sunset_min)
    off_spec = schedule.get("auto_off")
    if not isinstance(off_spec, dict):
        return start, None, False
    off = resolve_minute_of_day(off_spec, sunrise_min, sunset_min)
    return start, off, off <= start


def recommended_skip_mode(now_min: int, window: tuple[int, int | None, bool], scheduled_today_or_yesterday: bool) -> str:
    """#3 Smart Skip Next: picks `off_only` if mid-cycle of an active paired On->Off window."""
    start_min, off_min, overnight = window
    if off_min is None or not scheduled_today_or_yesterday:
        return "cycle"
    m = now_min % MINUTES_PER_DAY
    in_cycle = (m >= start_min or m < off_min) if overnight else (start_min <= m < off_min)
    return "off_only" if in_cycle else "cycle"


def is_dst_repeated_fold(dt_obj: _dt.datetime) -> bool:
    return getattr(dt_obj, "fold", 0) == 1


def capture_rescue_snapshot(entity_id: str, state: str, attrs: dict[str, Any], now_ms: int) -> dict[str, Any] | None:
    """#1 Captures active colour-mode + brightness% snapshot before a fade-out drives a light off."""
    if str(state).lower() != "on":
        return None
    bri_raw = attrs.get("brightness")
    if isinstance(bri_raw, int | float):
        bri_pct = max(1, min(100, int(round(float(bri_raw) * 100.0 / 255.0))))
    else:
        bri_pct = clamp_int(attrs.get("brightness_pct"), 1, 100, 100)
    cmode = str(attrs.get("color_mode") or "").lower()
    snap: dict[str, Any] = {
        "entity_id": entity_id,
        "brightness_pct": bri_pct,
        "color_mode": cmode,
        "captured_at_ms": int(now_ms),
        "off_at_ms": 0,
        "expired_or_cancelled": False,
    }
    if cmode == "color_temp" or attrs.get("color_temp_kelvin") is not None:
        kelvin = attrs.get("color_temp_kelvin")
        if kelvin is not None:
            snap["color_temp_kelvin"] = int(round(float(kelvin)))
    if cmode == "rgbww" and isinstance(attrs.get("rgbww_color"), list):
        snap["rgbww_color"] = [int(c) for c in attrs["rgbww_color"][:5]]
    elif cmode == "rgbw" and isinstance(attrs.get("rgbw_color"), list):
        snap["rgbw_color"] = [int(c) for c in attrs["rgbw_color"][:4]]
    elif cmode in ("rgb", "") and isinstance(attrs.get("rgb_color"), list):
        snap["rgb_color"] = [int(c) for c in attrs["rgb_color"][:3]]
    elif cmode == "xy" and isinstance(attrs.get("xy_color"), list):
        snap["xy_color"] = [float(c) for c in attrs["xy_color"][:2]]
    elif cmode == "hs" and isinstance(attrs.get("hs_color"), list):
        snap["hs_color"] = [float(c) for c in attrs["hs_color"][:2]]
    elif cmode == "white" and attrs.get("white") is not None:
        snap["white"] = int(attrs["white"])
    return snap


def should_apply_rescue(snapshot: dict[str, Any] | None, turned_on_ms: int, min_dwell_ms: int = MIN_OFF_DWELL_MS) -> bool:
    if not snapshot or snapshot.get("expired_or_cancelled"):
        return False
    bri = int(snapshot.get("brightness_pct") or 0)
    if not (1 <= bri <= 100):
        return False
    off_ms = int(snapshot.get("off_at_ms") or 0)
    if off_ms > 0 and (turned_on_ms - off_ms) < min_dwell_ms:
        return False
    return True


def should_cancel_rescue_for_call(service_data: dict[str, Any] | None) -> bool:
    if not isinstance(service_data, dict):
        return False
    return any(str(k).lower() in EXPLICIT_LIGHT_SERVICE_KEYS for k in service_data)


def rescue_restore_payload(snapshot: dict[str, Any]) -> dict[str, Any]:
    payload: dict[str, Any] = {"brightness_pct": clamp_int(snapshot.get("brightness_pct"), 1, 100, 100)}
    for key in ("color_temp_kelvin", "rgbww_color", "rgbw_color", "rgb_color", "xy_color", "hs_color", "white"):
        if snapshot.get(key) is not None:
            payload[key] = snapshot[key]
    return payload


def perceptual_brightness_pct(
    start_pct: int, target_pct: int, fraction: float, *, gamma_on: float = 1.8, gamma_off: float = 1.6
) -> int:
    """#2 Perceptual gamma brightness curve (`1.8` fade-in, `1.6` fade-out)."""
    t = max(0.0, min(1.0, float(fraction)))
    fade_in = target_pct >= start_pct
    if fade_in:
        curved = math.pow(t, max(1.0, min(3.0, gamma_on)))
    else:
        curved = 1.0 - math.pow(1.0 - t, max(1.0, min(3.0, gamma_off)))
    return max(0, min(100, int(round(start_pct + (target_pct - start_pct) * curved))))


def build_fade_steps(start_pct: int, target_pct: int, duration_sec: int) -> list[dict[str, Any]]:
    dur = max(15, min(3600, int(duration_sec)))
    count = 6 if dur <= 30 else (12 if dur <= 120 else (20 if dur <= 600 else 30))
    steps = []
    for idx in range(1, count + 1):
        pct = perceptual_brightness_pct(start_pct, target_pct, idx / count)
        steps.append(
            {
                "step": idx,
                "offset_sec": int(round(dur * idx / count)),
                "brightness_pct": pct,
                "omit_transition_on_off": idx == count and target_pct == 0,
            }
        )
    return steps


def detect_manual_override(
    expected_pct: int,
    observed_is_on: bool,
    observed_pct: int | None,
    *,
    expected_kelvin: int | None = None,
    observed_kelvin: int | None = None,
    expected_hue_deg: float | None = None,
    observed_hue_deg: float | None = None,
    expected_fade_down: bool = False,
) -> bool:
    if not observed_is_on:
        return not expected_fade_down or expected_pct > 3
    if observed_pct is not None and abs(observed_pct - expected_pct) > OVERRIDE_BRI_TOLERANCE_PCT:
        return True
    if expected_kelvin is not None and observed_kelvin is not None and abs(observed_kelvin - expected_kelvin) >= OVERRIDE_KELVIN_TOLERANCE:
        return True
    if expected_hue_deg is not None and observed_hue_deg is not None:
        raw = abs(observed_hue_deg - expected_hue_deg) % 360.0
        if min(raw, 360.0 - raw) >= OVERRIDE_HS_TOLERANCE_DEG:
            return True
    return False


def resolve_target_entities(
    schedule: dict[str, Any],
    candidates: list[dict[str, Any]],
    floor_by_area: dict[str, str],
) -> list[dict[str, Any]]:
    """#6 Expands floors & areas minus exclusions, dropping light-group & switch_as_x wrappers."""
    floors = {str(x).strip().lower() for x in (schedule.get("floor_ids") or []) if str(x).strip()}
    areas = {str(x).strip().lower() for x in (schedule.get("area_ids") or []) if str(x).strip()}
    explicit = {str(x).strip().lower() for x in (schedule.get("entity_ids") or []) if str(x).strip()}
    excluded = {str(x).strip().lower() for x in (schedule.get("exclude_entity_ids") or []) if str(x).strip()}
    out = []
    for c in candidates:
        eid = str(c.get("entity_id") or "").strip().lower()
        if not eid or eid in excluded:
            continue
        if c.get("is_group_wrapper") or c.get("is_switch_as_light"):
            continue
        area = str(c.get("area_id") or "").strip().lower()
        floor = str(floor_by_area.get(area) or floor_by_area.get(str(c.get("area_id") or "")) or "").strip().lower()
        if eid in explicit or (area and area in areas) or (floor and floor in floors):
            out.append(c)
    return sorted(out, key=lambda x: str(x.get("entity_id") or ""))


def clamp_kelvin_for_bulb(kelvin: int, candidate: dict[str, Any]) -> int:
    lo = max(1500, min(6500, int(candidate.get("min_color_temp_kelvin") or 2000)))
    hi = max(lo, min(9000, int(candidate.get("max_color_temp_kelvin") or 6500)))
    return max(lo, min(hi, int(kelvin)))


def supports_transition(supported_features: int) -> bool:
    return (int(supported_features or 0) & FEATURE_TRANSITION_BIT) != 0


def weekly_segments(schedule: dict[str, Any], sunrise_min: int = 390, sunset_min: int = 1140) -> list[tuple[int, int]]:
    start_min, off_min, _ = resolve_daily_window(schedule, sunrise_min, sunset_min)
    if off_min is None:
        dur = 15
    elif off_min > start_min:
        dur = max(1, off_min - start_min)
    else:
        dur = max(1, (MINUTES_PER_DAY - start_min) + off_min)
    days = schedule.get("days") or list(range(7))
    segs: list[tuple[int, int]] = []
    for d in sorted({int(x) % 7 for x in days}):
        s = d * MINUTES_PER_DAY + start_min
        e = s + dur
        if e <= MINUTES_PER_WEEK:
            segs.append((s, e))
        else:
            segs.append((s, MINUTES_PER_WEEK))
            segs.append((0, e - MINUTES_PER_WEEK))
    return sorted(segs)


def detect_conflicts(
    schedules: list[dict[str, Any]],
    candidates: list[dict[str, Any]],
    floor_by_area: dict[str, str],
    *,
    sunrise_min: int = 390,
    sunset_min: int = 1140,
) -> list[dict[str, Any]]:
    active = [s for s in schedules if s.get("enabled", True)]
    targets = {
        s["id"]: {str(c["entity_id"]) for c in resolve_target_entities(s, candidates, floor_by_area)}
        for s in active
    }
    segs = {s["id"]: weekly_segments(s, sunrise_min, sunset_min) for s in active}
    conflicts = []
    for i, a in enumerate(active):
        ta = targets[a["id"]]
        if not ta:
            continue
        for b in active[i + 1 :]:
            shared = ta & targets[b["id"]]
            if not shared:
                continue
            overlap = 0
            for sa, ea in segs[a["id"]]:
                for sb, eb in segs[b["id"]]:
                    o = min(ea, eb) - max(sa, sb)
                    if o > 0:
                        overlap += o
            if overlap > 0:
                conflicts.append(
                    {
                        "rule_a_id": a["id"],
                        "rule_b_id": b["id"],
                        "shared_entity_count": len(shared),
                        "overlap_minutes": overlap,
                    }
                )
    return conflicts


def daily_vacation_jitter_min(seed_key: str, date_iso: str, max_jitter_min: int) -> int:
    cap = max(0, min(60, int(max_jitter_min)))
    if cap == 0:
        return 0
    digest = hashlib.sha256(f"{seed_key}|{date_iso}".encode("utf-8")).digest()
    raw = (digest[0] << 8) | digest[1]
    return (raw % (cap * 2 + 1)) - cap


def apply_paired_vacation_jitter(start_min: int, end_min: int, max_jitter_min: int, seed_key: str, date_iso: str) -> tuple[int, int]:
    cap = max(0, min(60, int(max_jitter_min)))
    if cap == 0 or end_min <= start_min + 5:
        return start_min, end_min
    j_on = daily_vacation_jitter_min(f"{seed_key}:on", date_iso, cap)
    j_off = daily_vacation_jitter_min(f"{seed_key}:off", date_iso, cap)
    shifted_on = max(0, min(MINUTES_PER_DAY - 15, start_min + j_on))
    shifted_off = max(shifted_on + 10, min(MINUTES_PER_DAY - 1, end_min + j_off))
    return shifted_on, shifted_off
