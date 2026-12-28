"""Always-on server-side safety & routine evaluator for House Control."""

from __future__ import annotations

import json
import math
import re
import time
from typing import Any

from .const import DEFAULT_MAX_THERMOSTAT_RUN_SEC

ALLOWED_PROMISE_DOMAINS: frozenset[str] = frozenset(
    {
        "light",
        "switch",
        "climate",
        "cover",
        "lock",
        "fan",
        "media_player",
        "vacuum",
        "scene",
        "script",
        "notify",
        "valve",
        "input_boolean",
        "input_number",
    }
)

ALLOWED_THERMOSTAT_SWITCH_DOMAINS: frozenset[str] = frozenset(
    {"switch", "input_boolean", "climate", "fan", "light"}
)

_ENTITY_ID_RE = re.compile(r"^[a-z0-9_]+\.[a-z0-9_]+$")


def is_valid_entity_id(entity_id: str | None) -> bool:
    return bool(entity_id and _ENTITY_ID_RE.match(entity_id.strip()))


def normalize_thermostat(raw: dict[str, Any]) -> dict[str, Any]:
    """Validate and normalize a virtual thermostat config (snake_case or camelCase)."""
    if not isinstance(raw, dict):
        raise ValueError("Thermostat entry must be an object")
    sw_id = str(raw.get("switch_entity_id") or raw.get("switchEntityId") or "").strip()
    temp_id = str(raw.get("temp_sensor_entity_id") or raw.get("tempSensorEntityId") or "").strip()
    if not is_valid_entity_id(sw_id):
        raise ValueError(f"Invalid thermostat switch entity_id: {sw_id!r}")
    sw_domain = sw_id.split(".", 1)[0]
    if sw_domain not in ALLOWED_THERMOSTAT_SWITCH_DOMAINS:
        raise ValueError(f"Thermostat switch domain not permitted: {sw_domain!r}")
    if temp_id and not is_valid_entity_id(temp_id):
        raise ValueError(f"Invalid thermostat sensor entity_id: {temp_id!r}")
    target_temp = float(raw.get("target_temp_c", raw.get("targetTempC", 21.0)))
    hyst_raw = float(raw.get("hysteresis_c", raw.get("hysteresisC", 0.5)))
    if not math.isfinite(target_temp) or not math.isfinite(hyst_raw):
        raise ValueError("Thermostat temperature/hysteresis must be finite")
    return {
        "id": str(raw.get("id") or sw_id)[:120],
        "name": str(raw.get("name") or sw_id)[:120],
        "switch_entity_id": sw_id,
        "temp_sensor_entity_id": temp_id,
        "mode": "cool" if str(raw.get("mode") or "heat").lower() == "cool" else "heat",
        "target_temp_c": max(-40.0, min(60.0, target_temp)),
        "hysteresis_c": max(0.2, min(2.0, hyst_raw)),
        "enabled": bool(raw.get("enabled", True)),
    }


def extract_promise_calls(promise: dict[str, Any]) -> list[dict[str, Any]]:
    """Extract normalized service call specs from either calls[] or Android HousePromise fields."""
    notify_only = bool(promise.get("notify_only", promise.get("notifyOnly", False)))
    if notify_only:
        return []
    raw_calls = promise.get("calls")
    if isinstance(raw_calls, list) and raw_calls:
        out: list[dict[str, Any]] = []
        for c in raw_calls:
            if not isinstance(c, dict):
                raise ValueError("Promise call entry must be an object")
            domain = str(c.get("domain") or "").strip().lower()
            service = str(c.get("service") or "").strip().lower()
            eid = str(c.get("entity_id") or c.get("entityId") or "").strip()
            if domain not in ALLOWED_PROMISE_DOMAINS:
                raise ValueError(f"Promise service domain not permitted: {domain!r}")
            if not service or not re.match(r"^[a-z0-9_]+$", service):
                raise ValueError(f"Invalid promise service name: {service!r}")
            if eid and not is_valid_entity_id(eid):
                raise ValueError(f"Invalid promise entity_id: {eid!r}")
            data = c.get("data")
            out.append(
                {
                    "domain": domain,
                    "service": service,
                    "entity_id": eid,
                    "data": dict(data) if isinstance(data, dict) else {},
                }
            )
        return out

    domain = str(promise.get("domain") or "").strip().lower()
    service = str(promise.get("service") or "").strip().lower()
    eid = str(promise.get("entity_id") or promise.get("entityId") or "").strip()
    if domain not in ALLOWED_PROMISE_DOMAINS:
        raise ValueError(f"Promise service domain not permitted: {domain!r}")
    if not service or not re.match(r"^[a-z0-9_]+$", service):
        raise ValueError(f"Invalid promise service name: {service!r}")
    if eid and not is_valid_entity_id(eid):
        raise ValueError(f"Invalid promise entity_id: {eid!r}")
    raw_data = promise.get("service_data", promise.get("serviceDataJson"))
    parsed_data: dict[str, Any] = {}
    if isinstance(raw_data, dict):
        parsed_data = dict(raw_data)
    elif isinstance(raw_data, str) and raw_data.strip():
        try:
            loaded = json.loads(raw_data)
            if isinstance(loaded, dict):
                parsed_data = loaded
        except json.JSONDecodeError as exc:
            raise ValueError("Invalid promise serviceDataJson") from exc
    return [{"domain": domain, "service": service, "entity_id": eid, "data": parsed_data}]


ALLOWED_PROMISE_KEYS: frozenset[str] = frozenset(
    {
        "id",
        "title",
        "label",
        "domain",
        "service",
        "entity_id",
        "entityId",
        "service_data",
        "serviceDataJson",
        "calls",
        "trigger_kind",
        "triggerKind",
        "trigger_at_ms",
        "triggerAtMs",
        "condition_entity",
        "triggerConditionEntity",
        "condition_state",
        "triggerConditionState",
        "notify_only",
        "notifyOnly",
        "created_at_ms",
        "createdAtMs",
        "created_at",
        "createdAt",
        "actor",
    }
)


def validate_promise(raw: dict[str, Any]) -> dict[str, Any]:
    """Validate promise domain/entity allowlists and keep only allowed fields."""
    if not isinstance(raw, dict):
        raise ValueError("Promise must be an object")
    calls = extract_promise_calls(raw)
    cond_eid = str(raw.get("condition_entity") or raw.get("triggerConditionEntity") or "").strip()
    if cond_eid and not is_valid_entity_id(cond_eid):
        raise ValueError(f"Invalid promise condition entity_id: {cond_eid!r}")
    normalized = {k: v for k, v in raw.items() if k in ALLOWED_PROMISE_KEYS}
    normalized["calls"] = calls
    return normalized


def evaluate_thermostat(
    cfg: dict[str, Any],
    switch_state: str | None,
    switch_last_changed_sec: float | None,
    temp_c: float | None,
    now_sec: float | None = None,
    max_run_sec: int = DEFAULT_MAX_THERMOSTAT_RUN_SEC,
    cooldown_until_sec: float | None = None,
) -> str | None:
    """Return 'turn_on', 'turn_off', or None for a virtual thermostat config."""
    enabled = bool(cfg.get("enabled", False))
    sw_id = str(cfg.get("switch_entity_id") or cfg.get("switchEntityId") or "")
    is_climate = sw_id.startswith("climate.")
    sw_on = (switch_state not in ("off", "unavailable", "unknown", None, "")) if is_climate else (switch_state == "on")
    if not enabled:
        return "turn_off" if sw_on else None
    if temp_c is None or not math.isfinite(temp_c):
        return "turn_off" if sw_on else None

    ts = now_sec if now_sec is not None else time.time()
    if cooldown_until_sec and ts < cooldown_until_sec:
        return "turn_off" if sw_on else None
    if sw_on and switch_last_changed_sec and (ts - switch_last_changed_sec) >= max_run_sec:
        return "turn_off"

    target = float(cfg.get("target_temp_c", cfg.get("targetTempC", 21.0)))
    hyst_val = float(cfg.get("hysteresis_c", cfg.get("hysteresisC", 0.5)))
    if not math.isfinite(target) or not math.isfinite(hyst_val):
        return "turn_off" if sw_on else None
    hyst = max(0.2, min(2.0, hyst_val))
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
    kind = str(promise.get("trigger_kind") or promise.get("triggerKind") or "")
    created_at = int(
        promise.get(
            "created_at_ms",
            promise.get("createdAtMs", promise.get("created_at", promise.get("createdAt", 0))),
        )
        or 0
    )
    if kind == "at_time":
        target_ms = int(promise.get("trigger_at_ms", promise.get("triggerAtMs", 0)) or 0)
        return target_ms > 0 and ts >= target_ms
    if kind == "sunset":
        sun = states.get("sun.sun", {})
        if not sun:
            return False
        elev = (sun.get("attributes") or {}).get("elevation")
        below = sun.get("state") == "below_horizon" or (isinstance(elev, (int, float)) and elev <= 0.0)
        return below and (created_at == 0 or ts - created_at >= 60_000)
    if kind == "everyone_away":
        people = [v for k, v in states.items() if k.startswith("person.")]
        away = bool(people) and all(str(p.get("state") or "").lower() != "home" for p in people)
        return away and (created_at == 0 or ts - created_at >= 30_000)
    if kind == "entity_state":
        eid = str(promise.get("condition_entity") or promise.get("triggerConditionEntity") or "")
        want = str(promise.get("condition_state") or promise.get("triggerConditionState") or "")
        if not eid or not want:
            return False
        st = states.get(eid) or {}
        cur = st.get("state")
        if cur is None or str(cur).lower() != want.lower():
            return False
        if created_at > 0 and "last_changed" in st:
            return int(float(st["last_changed"]) * 1000) >= created_at
        return True
    return False
