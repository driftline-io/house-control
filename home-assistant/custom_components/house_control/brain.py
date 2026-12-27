"""Always-on server-side safety & routine evaluator for House Control."""

from __future__ import annotations

import time
from typing import Any

from .const import DEFAULT_MAX_THERMOSTAT_RUN_SEC


def evaluate_thermostat(
    cfg: dict[str, Any],
    switch_state: str | None,
    switch_last_changed_sec: float | None,
    temp_c: float | None,
    now_sec: float | None = None,
    max_run_sec: int = DEFAULT_MAX_THERMOSTAT_RUN_SEC,
) -> str | None:
    """Return 'turn_on', 'turn_off', or None for a virtual thermostat config."""
    enabled = bool(cfg.get("enabled", False))
    sw_on = switch_state == "on"
    if not enabled:
        return "turn_off" if sw_on else None
    if temp_c is None:
        return "turn_off" if sw_on else None

    ts = now_sec if now_sec is not None else time.time()
    if sw_on and switch_last_changed_sec and (ts - switch_last_changed_sec) >= max_run_sec:
        return "turn_off"

    target = float(cfg.get("target_temp_c", 21.0))
    hyst = max(0.2, min(2.0, float(cfg.get("hysteresis_c", 0.5))))
    mode = str(cfg.get("mode", "heat")).lower()

    if mode == "cool":
        if temp_c >= target + hyst and not sw_on:
            return "turn_on"
        if temp_c <= target - hyst and sw_on:
            return "turn_off"
        return None

    if temp_c <= target - hyst and not sw_on:
        return "turn_on"
    if temp_c >= target + hyst and sw_on:
        return "turn_off"
    return None


def is_promise_due(
    promise: dict[str, Any],
    states: dict[str, dict[str, Any]],
    now_ms: int | None = None,
) -> bool:
    """Pure evaluator for One-Off Promises running inside Home Assistant."""
    ts = now_ms if now_ms is not None else int(time.time() * 1000)
    kind = str(promise.get("trigger_kind", ""))
    if kind == "at_time":
        target_ms = int(promise.get("trigger_at_ms", 0))
        return target_ms > 0 and ts >= target_ms
    if kind == "sunset":
        sun = states.get("sun.sun", {})
        return sun.get("state") == "below_horizon"
    if kind == "everyone_away":
        people = [v for k, v in states.items() if k.startswith("person.")]
        return bool(people) and all(p.get("state") != "home" for p in people)
    if kind == "entity_state":
        eid = str(promise.get("condition_entity", ""))
        want = str(promise.get("condition_state", ""))
        if not eid or not want:
            return False
        cur = states.get(eid, {}).get("state")
        return cur == want
    return False
