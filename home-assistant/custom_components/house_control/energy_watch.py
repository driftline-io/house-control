"""Pure-Python clean-room energy insights inspired by `ainnovatedev/fusewatch-homeassistant` (#1–#4).

Includes:
- #1 Per-phase amperage headroom + 5-minute staleness guard (`FUSE_MAX_AGE_MS`)
- #2 Dynamic wholesale spot price slots + debounced good-moment edge evaluator
- #3 Gap-safe, silence-aware cumulative electricity & gas meter ledger with `approximate` flag
- #4 Battery arbitrage mode summary + carried-over value separation

Zero Home Assistant imports so unit tests run directly with `python3 -B -m unittest`.
"""

from __future__ import annotations

import math
from typing import Any

QUARTER_SEC = 900
FUSE_MAX_AGE_MS = 5 * 60_000
ELECTRICITY_MAX_GAP_SEC = QUARTER_SEC + 30
GAS_MAX_GAP_SEC = 2 * 3600
ELECTRICITY_SILENCE_JUMP = 0.3
GAS_SILENCE_JUMP = 3.0
MAX_FIXED_JUMP = 5.0
MAX_JUMP_PER_HOUR = 100.0
KEPT_DAYS_SEC = 3 * 86400


def evaluate_fuse_headroom(
    phases: list[dict[str, Any]],
    fuse_amps: float,
    limit_amps: float | None = None,
    *,
    protection_active: bool = False,
    measured_at_ms: int = 0,
    now_ms: int = 0,
) -> dict[str, Any]:
    """#1 Computes per-phase load tiers and refuses 'guarded' when telemetry is >5m old."""
    safe_fuse = max(10.0, min(400.0, float(fuse_amps)))
    eff_limit = max(10.0, min(safe_fuse, float(limit_amps) if limit_amps is not None else safe_fuse))
    stale = measured_at_ms <= 0 or (now_ms - measured_at_ms) > FUSE_MAX_AGE_MS
    out_phases = []
    for p in phases:
        amp_raw = p.get("amp")
        watt_raw = p.get("watt")
        amp = abs(float(amp_raw)) if isinstance(amp_raw, int | float) and math.isfinite(amp_raw) else None
        watt = float(watt_raw) if isinstance(watt_raw, int | float) and math.isfinite(watt_raw) else None
        feeding = (watt is not None and watt < -1.0) or (isinstance(amp_raw, int | float) and float(amp_raw) < -0.05)
        ratio = (amp / eff_limit) if (amp is not None and eff_limit > 0) else 0.0
        level = "full" if ratio >= 0.90 else ("tight" if ratio >= 0.70 else "room")
        out_phases.append(
            {
                "name": str(p.get("name") or "L1"),
                "amp": round(amp, 2) if amp is not None else None,
                "watt": round(watt, 1) if watt is not None else None,
                "feeding_to_grid": feeding,
                "level": level,
            }
        )
    return {
        "phases": out_phases,
        "fuse_amps": safe_fuse,
        "limit_amps": limit_amps,
        "guarded": (not stale) and bool(protection_active),
        "stale": stale,
        "measured_at_ms": int(measured_at_ms),
    }


def evaluate_good_moment(
    slots: list[dict[str, Any]],
    now_sec: int,
    cheap_threshold: float,
    *,
    car_threshold: float | None = None,
    previous_was_good: bool = False,
    previous_was_available: bool = True,
    sensor_available: bool = True,
) -> dict[str, Any]:
    """#2 Debounced good-moment & car-charging evaluator (never double-fires on reconnect)."""
    if not sensor_available or not slots:
        return {
            "is_good_now": False,
            "car_charge_now": False,
            "available": False,
            "trigger_rising_edge": False,
        }
    car_cap = cheap_threshold if car_threshold is None else car_threshold
    ordered = sorted(slots, key=lambda s: int(s.get("start_ts", 0)))
    cur = next(
        (
            s
            for s in ordered
            if int(s.get("start_ts", 0)) <= now_sec < int(s.get("start_ts", 0)) + max(60, int(s.get("duration_sec", QUARTER_SEC)))
        ),
        None,
    ) or next((s for s in ordered if int(s.get("start_ts", 0)) >= now_sec), ordered[-1])
    price = float(cur.get("buy_price", 0.0))
    good_now = price <= cheap_threshold
    car_now = price <= car_cap
    rising = previous_was_available and (not previous_was_good) and good_now
    return {
        "is_good_now": good_now,
        "car_charge_now": car_now,
        "available": True,
        "current_price": price,
        "trigger_rising_edge": rising,
    }


def _floor_quarter(ts_sec: int) -> int:
    return (int(ts_sec) // QUARTER_SEC) * QUARTER_SEC


def _quarter_range(start_sec: int, end_sec: int) -> list[int]:
    first = max(_floor_quarter(start_sec), _floor_quarter(end_sec - KEPT_DAYS_SEC))
    out = list(range(first, max(first + 1, int(math.ceil(end_sec))), QUARTER_SEC))
    return out or [_floor_quarter(end_sec)]


def record_meter_reading(
    prior: dict[str, Any] | None,
    sensor_id: str,
    ts_sec: int,
    value: float,
    reported_sec: int | None = None,
    *,
    is_gas: bool = False,
) -> dict[str, Any]:
    """#3 Updates a meter ledger with HA restart restore, silence, and replacement jump guards."""
    safe_rep = int(ts_sec if reported_sec is None else min(reported_sec, ts_sec))
    ts_sec = int(ts_sec)
    if not prior:
        return {
            "sensor_id": sensor_id,
            "since_sec": ts_sec,
            "last_ts_sec": ts_sec,
            "last_value": float(value),
            "last_reported_sec": safe_rep,
            "quarters": {},
            "uncertain": [],
            "returned_at_sec": None,
        }
    silence_gap = GAS_MAX_GAP_SEC if is_gas else ELECTRICITY_MAX_GAP_SEC
    silence_jump = GAS_SILENCE_JUMP if is_gas else ELECTRICITY_SILENCE_JUMP
    used = float(value) - float(prior["last_value"])
    start_ts = int(prior["last_ts_sec"])
    returned = prior.get("returned_at_sec")
    if abs(used) > 1e-9:
        returned = None
    elif ts_sec - start_ts > ELECTRICITY_MAX_GAP_SEC:
        returned = ts_sec
    if returned is not None and (safe_rep - int(returned)) <= silence_gap:
        out = dict(prior)
        out["last_ts_sec"] = ts_sec
        out["returned_at_sec"] = returned
        return out
    returned = None

    last_rep = int(prior["last_reported_sec"])
    if (ts_sec - last_rep) > silence_gap and used > silence_jump:
        start_ts = min(start_ts, last_rep)
    elapsed = max(0, ts_sec - start_ts)
    max_jump = MAX_FIXED_JUMP + MAX_JUMP_PER_HOUR * (elapsed / 3600.0)
    quarters = {int(k): float(v) for k, v in (prior.get("quarters") or {}).items()}
    uncertain = {int(q) for q in (prior.get("uncertain") or [])}

    if used < -1e-6 or used > max_jump:
        uncertain.update(_quarter_range(start_ts, ts_sec))
        uncertain.add(_floor_quarter(ts_sec))
    elif used > 0:
        if elapsed <= 0:
            q = _floor_quarter(ts_sec)
            quarters[q] = quarters.get(q, 0.0) + used
        else:
            for q in _quarter_range(start_ts, ts_sec):
                overlap = min(q + QUARTER_SEC, ts_sec) - max(q, start_ts)
                if overlap > 0:
                    quarters[q] = quarters.get(q, 0.0) + used * overlap / elapsed
                if elapsed > ELECTRICITY_MAX_GAP_SEC:
                    uncertain.add(q)
    return {
        "sensor_id": sensor_id,
        "since_sec": int(prior["since_sec"]),
        "last_ts_sec": ts_sec,
        "last_value": float(value),
        "last_reported_sec": safe_rep,
        "quarters": {str(k): v for k, v in quarters.items()},
        "uncertain": sorted(uncertain),
        "returned_at_sec": returned,
    }


def summarize_day_cost(
    usage_meters: list[dict[str, Any]],
    feed_in_meters: list[dict[str, Any]],
    buy_prices: dict[int, float],
    sell_prices: dict[int, float],
    day_start_sec: int,
    day_end_sec: int,
    now_sec: int,
    *,
    gas_meter: dict[str, Any] | None = None,
    gas_price: float | None = None,
    fixed_daily: float = 0.0,
) -> dict[str, Any]:
    """#3 Summarizes daily utility bill & flags `approximate = True` if any gap/reset/missing price."""
    approximate = False
    usage_cost = 0.0
    export_credit = 0.0
    gas_cost = 0.0

    def _check(m: dict[str, Any]) -> None:
        nonlocal approximate
        end = min(day_end_sec, now_sec)
        if int(m["since_sec"]) > day_start_sec or int(m["last_ts_sec"]) < end - ELECTRICITY_MAX_GAP_SEC:
            approximate = True
        if any(day_start_sec <= int(q) < day_end_sec for q in (m.get("uncertain") or [])):
            approximate = True

    fb_buy = (sum(buy_prices.values()) / len(buy_prices)) if buy_prices else None
    fb_sell = (sum(sell_prices.values()) / len(sell_prices)) if sell_prices else None

    for m in usage_meters:
        _check(m)
        for q_str, kwh in (m.get("quarters") or {}).items():
            q = int(q_str)
            if not (day_start_sec <= q < day_end_sec):
                continue
            rate = buy_prices.get(q)
            if rate is None:
                approximate = True
                rate = fb_buy
            if rate is not None:
                usage_cost += float(kwh) * rate

    for m in feed_in_meters:
        _check(m)
        for q_str, kwh in (m.get("quarters") or {}).items():
            q = int(q_str)
            if not (day_start_sec <= q < day_end_sec):
                continue
            rate = sell_prices.get(q)
            if rate is None:
                approximate = True
                rate = fb_sell
            if rate is not None:
                export_credit += float(kwh) * rate

    if gas_meter is not None and gas_price is not None:
        _check(gas_meter)
        for q_str, vol in (gas_meter.get("quarters") or {}).items():
            if day_start_sec <= int(q_str) < day_end_sec:
                gas_cost += float(vol) * gas_price

    return {
        "usage_cost": round(usage_cost, 4),
        "feed_in_credit": round(export_credit, 4),
        "gas_cost": round(gas_cost, 4),
        "fixed_costs": round(fixed_daily, 4),
        "total_cost": round(usage_cost - export_credit + gas_cost + fixed_daily, 4),
        "approximate": approximate,
    }


def summarize_battery_arbitrage(
    slots: list[dict[str, Any]],
    now_sec: int,
    *,
    carried_over_value: float | None = None,
    today_gain_value: float | None = None,
) -> dict[str, Any]:
    """#4 Summarizes active/next battery mode plus carried-over charge separation."""
    cur_q = _floor_quarter(now_sec)
    ordered = sorted(slots, key=lambda s: int(s.get("start_ts", 0)))
    cur_slot = next((s for s in ordered if _floor_quarter(int(s.get("start_ts", 0))) == cur_q), None)
    cur_mode = str(cur_slot.get("battery_mode") or "none").lower() if cur_slot else "none"
    until_sec = None
    next_mode = None
    if cur_mode != "none":
        for s in ordered:
            if int(s.get("start_ts", 0)) >= cur_q:
                m = str(s.get("battery_mode") or "none").lower()
                if m != cur_mode:
                    until_sec = int(s["start_ts"])
                    next_mode = m
                    break
    return {
        "current_mode": cur_mode,
        "until_epoch_sec": until_sec,
        "next_mode": next_mode,
        "carried_over_value": carried_over_value,
        "today_gain_value": today_gain_value,
        "provisional": carried_over_value is not None,
    }
