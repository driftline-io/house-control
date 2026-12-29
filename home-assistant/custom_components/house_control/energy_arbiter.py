"""Pure-Python clean-room energy arbiter, PV health, load shedding, open-window holds, and timed commands.

Zero Home Assistant imports so unit tests run directly with `python3 -B -m unittest`.
"""

from __future__ import annotations

import math
from typing import Any

BATTERY_PRIORITY_ID = "home_battery"
FROZEN_BATTERY_MS = 3_600_000
PLAUSIBILITY_CONFIRM_MS = 120_000
NIGHT_SOLAR_THRESHOLD_W = 50.0
ALLOWED_TIMED_DOMAINS = frozenset({"light", "switch", "cover", "fan", "climate", "media_player"})
ALLOWED_TIMED_SERVICES_BY_DOMAIN: dict[str, frozenset[str]] = {
    "light": frozenset({"turn_on", "turn_off"}),
    "switch": frozenset({"turn_on", "turn_off"}),
    "fan": frozenset({"turn_on", "turn_off"}),
    "cover": frozenset({"open_cover", "close_cover", "stop_cover"}),
    "climate": frozenset({"turn_on", "turn_off", "set_hvac_mode"}),
    "media_player": frozenset({"turn_on", "turn_off", "media_play", "media_pause", "media_stop"}),
}


def _pick(raw: dict[str, Any], snake: str, camel: str, default: Any = None) -> Any:
    if snake in raw and raw[snake] is not None:
        return raw[snake]
    if camel in raw and raw[camel] is not None:
        return raw[camel]
    return default


def normalize_arbiter_config(raw: Any) -> dict[str, Any]:
    """Accept snake_case or camelCase Surplus Arbiter config and normalize to snake_case."""
    if not isinstance(raw, dict):
        return {"enabled": False, "loads": [], "priority_order": [BATTERY_PRIORITY_ID]}
    raw_loads = _pick(raw, "loads", "loads", []) or []
    loads: list[dict[str, Any]] = []
    if isinstance(raw_loads, list):
        for item in raw_loads[:64]:
            if not isinstance(item, dict):
                continue
            eid = str(_pick(item, "entity_id", "entityId", "")).strip()
            if not eid or "." not in eid:
                continue
            nom = float(_pick(item, "nominal_watts", "nominalWatts", 1000.0))
            tol = float(_pick(item, "tolerated_import_w", "toleratedImportW", 0.0))
            loads.append(
                {
                    "entity_id": eid,
                    "name": str(_pick(item, "name", "name", eid)).strip()[:64],
                    "enabled": bool(_pick(item, "enabled", "enabled", True)),
                    "nominal_watts": nom if math.isfinite(nom) and nom >= 0 else 1000.0,
                    "tolerated_import_w": tol if math.isfinite(tol) and tol >= 0 else 0.0,
                    "min_run_sec": max(0, int(_pick(item, "min_run_sec", "minRunSec", 300))),
                    "min_rest_sec": max(0, int(_pick(item, "min_rest_sec", "minRestSec", 300))),
                }
            )
    order_raw = _pick(raw, "priority_order", "priorityOrder", []) or []
    order = [str(x).strip() for x in order_raw if str(x).strip()] if isinstance(order_raw, list) else []
    if BATTERY_PRIORITY_ID not in order:
        order.append(BATTERY_PRIORITY_ID)
    return {
        "enabled": bool(_pick(raw, "enabled", "enabled", False)),
        "priority_order": order[:65],
        "loads": loads,
        "engage_margin_w": max(0.0, float(_pick(raw, "engage_margin_w", "engageMarginW", 100.0))),
        "engage_hold_sec": max(0, int(_pick(raw, "engage_hold_sec", "engageHoldSec", 120))),
        "release_hold_sec": max(0, int(_pick(raw, "release_hold_sec", "releaseHoldSec", 600))),
        "smoothing_sec": max(10, int(_pick(raw, "smoothing_sec", "smoothingSec", 60))),
        "meter_stale_sec": max(30, int(_pick(raw, "meter_stale_sec", "meterStaleSec", 300))),
        "manual_override_sec": max(300, int(_pick(raw, "manual_override_sec", "manualOverrideSec", 7200))),
        "grid_power_entity_id": str(_pick(raw, "grid_power_entity_id", "gridPowerEntityId", "")).strip()[:128],
        "battery_power_entity_id": str(_pick(raw, "battery_power_entity_id", "batteryPowerEntityId", "")).strip()[:128],
    }


def normalize_load_shedding_config(raw: Any) -> dict[str, Any]:
    """Accept snake_case or camelCase Load Shedding config and normalize to snake_case."""
    if not isinstance(raw, dict):
        return {"enabled": False, "priority_entity_ids": []}
    sub_w = float(_pick(raw, "subscribed_power_w", "subscribedPowerW", 12_000.0))
    shed_pct = max(50, min(100, int(_pick(raw, "shed_threshold_pct", "shedThresholdPct", 90))))
    restore_pct = max(30, min(shed_pct - 5, int(_pick(raw, "restore_threshold_pct", "restoreThresholdPct", 78))))
    prio_raw = _pick(raw, "priority_entity_ids", "priorityEntityIds", []) or []
    prio = [str(e).strip() for e in prio_raw if str(e).strip() and "." in str(e)] if isinstance(prio_raw, list) else []
    return {
        "enabled": bool(_pick(raw, "enabled", "enabled", False)),
        "subscribed_power_w": sub_w if math.isfinite(sub_w) and sub_w >= 1000.0 else 12_000.0,
        "shed_threshold_pct": shed_pct,
        "restore_threshold_pct": restore_pct,
        "priority_entity_ids": prio[:32],
        "grid_power_entity_id": str(_pick(raw, "grid_power_entity_id", "gridPowerEntityId", "")).strip()[:128],
    }


def normalize_pv_day(raw: Any) -> dict[str, Any]:
    """Validate and normalize a daily clear-sky PV ratio record."""
    if not isinstance(raw, dict):
        raise ValueError("PV day entry must be an object")
    date_iso = str(_pick(raw, "date_iso", "dateIso", "")).strip()[:10]
    if len(date_iso) != 10 or date_iso[4] != "-" or date_iso[7] != "-":
        raise ValueError("Invalid date_iso in PV day entry")
    ratio_raw = _pick(raw, "ratio", "ratio", None)
    if isinstance(ratio_raw, bool) or ratio_raw is None:
        raise ValueError("Missing numeric ratio in PV day entry")
    ratio = float(ratio_raw)
    if not math.isfinite(ratio) or ratio < 0.0:
        raise ValueError("Invalid ratio in PV day entry")
    q_hrs = max(0, int(_pick(raw, "qualifying_hours", "qualifyingHours", 0)))
    prod_wh = float(_pick(raw, "total_production_wh", "totalProductionWh", 0.0))
    return {
        "date_iso": date_iso,
        "ratio": ratio,
        "qualifying_hours": q_hrs,
        "total_production_wh": prod_wh if math.isfinite(prod_wh) and prod_wh >= 0.0 else 0.0,
    }


def evaluate_battery_plausibility(
    battery_w: float,
    grid_w: float,
    solar_w: float | None,
    max_load_w: float,
    unchanged_ms: int | None,
    now_ms: int,
    oldest_report_ms: int,
    changed_at_ms: int | None,
    prev: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Cross-checks battery telemetry against solar, grid, and largest load (2-minute confirmation)."""
    st = dict(prev or {})
    refused_at = st.get("refused_at_ms")
    against_since = st.get("against_since_ms")
    is_frozen = battery_w != 0.0 and unchanged_ms is not None and unchanged_ms > FROZEN_BATTERY_MS
    solar_safe = max(0.0, float(solar_w) if solar_w is not None else 0.0)
    supply_w = solar_safe + max(0.0, grid_w) + max(0.0, -battery_w)
    use_w = max(0.0, battery_w) + (max(0.0, max_load_w) if solar_safe < NIGHT_SOLAR_THRESHOLD_W else 0.0)
    impossible = (solar_w is not None or is_frozen) and (use_w > supply_w + 200.0 + 0.05 * (supply_w + use_w))
    contradicted = impossible if refused_at is None else (not impossible and (changed_at_ms is None or changed_at_ms > refused_at))
    if not contradicted:
        return {"refused_at_ms": refused_at, "against_since_ms": None, "refused": refused_at is not None}
    since = int(against_since) if against_since is not None else int(now_ms)
    if int(oldest_report_ms) - since < PLAUSIBILITY_CONFIRM_MS:
        return {"refused_at_ms": refused_at, "against_since_ms": since, "refused": refused_at is not None}
    next_refused = int(now_ms) if impossible else None
    return {"refused_at_ms": next_refused, "against_since_ms": None, "refused": next_refused is not None}


def compute_arbiter_balance_w(
    grid_import_w: float | None,
    battery_charge_w: float | None,
    *,
    has_battery: bool = False,
    battery_refused: bool = False,
) -> float | None:
    if grid_import_w is None or not math.isfinite(grid_import_w):
        return None
    if not has_battery:
        return -float(grid_import_w)
    if battery_refused or battery_charge_w is None or not math.isfinite(battery_charge_w):
        return None
    return float(battery_charge_w) - float(grid_import_w)


def evaluate_surplus_arbiter(
    config: dict[str, Any],
    snapshot: dict[str, Any],
    prev_state: dict[str, Any] | None = None,
) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    """Single-referee priority solar surplus arbiter with battery rank, hold times, and manual step-aside."""
    st = dict(prev_state or {})
    if not config.get("enabled") or not config.get("loads"):
        return st, []
    now_ms = int(snapshot.get("now_ms") or 0)
    stale_ms = max(30, int(config.get("meter_stale_sec") or 300)) * 1000
    grid_w = snapshot.get("grid_import_w")
    grid_ts = int(snapshot.get("grid_measured_at_ms") or 0)
    has_bat = bool(snapshot.get("has_battery"))
    bat_w = snapshot.get("battery_charge_w")
    bat_ts = int(snapshot.get("battery_measured_at_ms") or 0)
    bat_refused = bool(snapshot.get("battery_refused"))
    grid_stale = grid_w is None or grid_ts <= 0 or (now_ms - grid_ts) > stale_ms
    bat_stale = has_bat and (bat_refused or bat_w is None or bat_ts <= 0 or (now_ms - bat_ts) > stale_ms)
    balance_now = compute_arbiter_balance_w(grid_w, bat_w, has_battery=has_bat, battery_refused=bat_refused)
    load_states = {str(k): dict(v) for k, v in (st.get("load_states") or {}).items()}
    journal = list(st.get("journal") or [])
    actions: list[dict[str, Any]] = []

    if grid_stale or bat_stale or balance_now is None:
        reason = "Battery reading refused" if bat_refused else ("Grid meter silent" if grid_stale else "Battery silent")
        for load in config.get("loads") or []:
            eid = str(load.get("entity_id") or "")
            if not eid or not load.get("enabled", True):
                continue
            cur = dict(load_states.get(eid) or {})
            cur["engage_eligible_since_ms"] = None
            cur["release_eligible_since_ms"] = None
            if cur.get("granted"):
                actions.append({"entity_id": eid, "turn_on": False, "reason": reason})
                journal.append({"ts_ms": now_ms, "entity_id": eid, "action": "revoke", "reason": reason})
                cur["granted"] = False
                cur["revoked_at_ms"] = now_ms
            load_states[eid] = cur
        return {**st, "load_states": load_states, "journal": journal[-80:], "meter_stale": True, "status_note": reason}, actions

    export_now = -float(grid_w)
    smooth_ms = max(10, int(config.get("smoothing_sec") or 60)) * 1000
    samples = [s for s in (st.get("samples") or []) if now_ms - int(s.get("ts_ms", 0)) <= smooth_ms]
    samples.append({"ts_ms": now_ms, "balance_w": balance_now, "export_w": export_now})
    samples = samples[-120:]
    smooth_bal = sum(float(s["balance_w"]) for s in samples) / len(samples)
    smooth_exp = sum(float(s["export_w"]) for s in samples) / len(samples)

    order = list(dict.fromkeys([str(x) for x in (config.get("priority_order") or [])]))
    if BATTERY_PRIORITY_ID not in order:
        order.append(BATTERY_PRIORITY_ID)
    loads = [l for l in (config.get("loads") or []) if l.get("enabled", True) and l.get("entity_id")]
    for l in loads:
        if l["entity_id"] not in order:
            order.append(l["entity_id"])
    bat_rank = order.index(BATTERY_PRIORITY_ID)
    by_id = {str(l["entity_id"]): l for l in loads}
    ordered_loads = [by_id[eid] for eid in order if eid in by_id]
    margin = max(0.0, float(100.0 if config.get("engage_margin_w") is None else config.get("engage_margin_w")))
    eng_hold = max(0, int(120 if config.get("engage_hold_sec") is None else config.get("engage_hold_sec"))) * 1000
    rel_hold = max(0, int(600 if config.get("release_hold_sec") is None else config.get("release_hold_sec"))) * 1000
    override_ms = max(300, int(config.get("manual_override_sec") or 7200)) * 1000
    actual_on_map = snapshot.get("load_on") or {}
    watts_map = snapshot.get("load_watts") or {}

    for load in ordered_loads:
        eid = str(load["entity_id"])
        rt = dict(load_states.get(eid) or {})
        if int(rt.get("manual_until_ms") or 0) > now_ms:
            continue
        live_w = watts_map.get(eid)
        if rt.get("granted") and isinstance(live_w, int | float) and not isinstance(live_w, bool) and math.isfinite(float(live_w)) and float(live_w) > 20.0:
            prev_l = rt.get("learned_watts")
            rt["learned_watts"] = float(live_w) if prev_l is None else (0.75 * float(prev_l) + 0.25 * float(live_w))
            rt["learned_runs"] = min(200, int(rt.get("learned_runs") or 0) + 1)
        actual_on = actual_on_map.get(eid)
        if actual_on is not None and bool(rt.get("granted")) != bool(actual_on) and rt.get("last_expected_on") == bool(rt.get("granted")):
            since = int(rt.get("mismatch_since_ms") or now_ms)
            if now_ms - since >= 60_000:
                rt["granted"] = False
                rt["manual_until_ms"] = now_ms + override_ms
                rt["mismatch_since_ms"] = None
                journal.append({"ts_ms": now_ms, "entity_id": eid, "action": "manual_override", "reason": "Manual switch override"})
            else:
                rt["mismatch_since_ms"] = since
        else:
            rt["mismatch_since_ms"] = None
            rt["last_expected_on"] = bool(rt.get("granted"))
        load_states[eid] = rt

    rem_bal, rem_exp = smooth_bal, smooth_exp
    for load in reversed(ordered_loads):
        eid = str(load["entity_id"])
        rt = dict(load_states.get(eid) or {})
        if not rt.get("granted") or int(rt.get("manual_until_ms") or 0) > now_ms:
            continue
        above_bat = (not has_bat) or (order.index(eid) < bat_rank)
        pool = rem_bal if above_bat else min(rem_bal, rem_exp)
        tol = 0.0 if has_bat else max(0.0, float(load.get("tolerated_import_w") or 0.0))
        min_run = max(0, int(load.get("min_run_sec") or 0)) * 1000
        deficit = (pool < -tol) or (has_bat and rem_bal < 0.0)
        if deficit:
            since = int(rt.get("release_eligible_since_ms") or now_ms)
            if (now_ms - int(rt.get("granted_at_ms") or 0) >= min_run) and (now_ms - since >= rel_hold):
                eff = float(rt.get("learned_watts") or load.get("nominal_watts") or 0.0)
                actions.append({"entity_id": eid, "turn_on": False, "reason": "Solar deficit"})
                journal.append({"ts_ms": now_ms, "entity_id": eid, "action": "revoke", "reason": "Solar deficit"})
                rem_bal += eff
                rem_exp += eff
                rt["granted"] = False
                rt["revoked_at_ms"] = now_ms
                rt["last_expected_on"] = False
                rt["release_eligible_since_ms"] = None
            else:
                rt["release_eligible_since_ms"] = since
        else:
            rt["release_eligible_since_ms"] = None
        load_states[eid] = rt

    for load in ordered_loads:
        eid = str(load["entity_id"])
        rt = dict(load_states.get(eid) or {})
        if rt.get("granted") or int(rt.get("manual_until_ms") or 0) > now_ms:
            continue
        rest_ms = max(0, int(load.get("min_rest_sec") or 0)) * 1000
        if int(rt.get("revoked_at_ms") or 0) > 0 and (now_ms - int(rt["revoked_at_ms"])) < rest_ms:
            continue
        above_bat = (not has_bat) or (order.index(eid) < bat_rank)
        pool = rem_bal if above_bat else min(rem_bal, rem_exp)
        need = max(50.0, float(rt.get("learned_watts") or load.get("nominal_watts") or 0.0))
        if pool >= need + margin:
            since = int(rt.get("engage_eligible_since_ms") or now_ms)
            if now_ms - since >= eng_hold:
                actions.append({"entity_id": eid, "turn_on": True, "reason": f"Surplus {int(pool)} W"})
                journal.append({"ts_ms": now_ms, "entity_id": eid, "action": "grant", "reason": f"Surplus {int(pool)} W"})
                rem_bal -= need
                rem_exp -= need
                rt["granted"] = True
                rt["granted_at_ms"] = now_ms
                rt["last_expected_on"] = True
                rt["engage_eligible_since_ms"] = None
            else:
                rt["engage_eligible_since_ms"] = since
        else:
            rt["engage_eligible_since_ms"] = None
        load_states[eid] = rt

    return {
        "samples": samples,
        "load_states": load_states,
        "journal": journal[-80:],
        "smoothed_balance_w": round(smooth_bal, 1),
        "smoothed_export_w": round(smooth_exp, 1),
        "meter_stale": False,
        "status_note": f"Solar surplus {int(smooth_bal)} W" if smooth_bal >= 0 else f"Deficit {int(-smooth_bal)} W",
    }, actions


def compute_daily_clear_sky_ratio(date_iso: str, samples: list[dict[str, Any]]) -> dict[str, Any] | None:
    clear = [
        s for s in samples
        if 10 <= int(s.get("local_hour", -1)) <= 15
        and float(s.get("direct_beam_fraction", 0.0)) > 0.75
        and float(s.get("poa_irradiance_wh_m2", 0.0)) > 50.0
        and float(s.get("production_wh", -1.0)) >= 0.0
    ]
    if len(clear) < 4:
        return None
    prod = sum(float(s["production_wh"]) for s in clear)
    irr = sum(float(s["poa_irradiance_wh_m2"]) for s in clear)
    if irr <= 0.0:
        return None
    return {"date_iso": str(date_iso), "ratio": prod / irr, "qualifying_hours": len(clear), "total_production_wh": prod}


def evaluate_pv_health(
    daily_ratios: list[dict[str, Any]],
    capacity_reset_date: str | None = None,
    prev: dict[str, Any] | None = None,
) -> dict[str, Any]:
    prev_st = dict(prev or {})
    reset_changed = bool(capacity_reset_date) and capacity_reset_date != prev_st.get("capacity_reset_date")
    scoped = sorted(
        [d for d in daily_ratios if not capacity_reset_date or str(d.get("date_iso", "")) >= capacity_reset_date],
        key=lambda d: str(d.get("date_iso", "")),
    )[-180:]
    if len(scoped) < 30:
        return {
            "baseline_ratio": None,
            "frozen_alert_ratio": None,
            "alert_active": False,
            "capacity_reset_date": capacity_reset_date,
            "qualifying_days_count": len(scoped),
            "summary": f"Monitoring reset ({len(scoped)}/30 clear days)" if reset_changed else f"Collecting baseline ({len(scoped)}/30 clear days)",
        }
    vals = sorted(float(d["ratio"]) for d in scoped)
    p80_idx = min(len(vals) - 1, max(0, math.ceil(0.80 * len(vals)) - 1))
    p80_ref = vals[p80_idx]
    prev_alert = bool(prev_st.get("alert_active")) and not reset_changed
    active_base = float(prev_st.get("frozen_alert_ratio") or p80_ref) if prev_alert else p80_ref
    threshold = active_base * 0.90
    tail = scoped[-3:]
    low_streak = 0
    for d in reversed(tail):
        if float(d["ratio"]) < threshold:
            low_streak += 1
        else:
            break
    rec_streak = 0
    for d in reversed(tail):
        if float(d["ratio"]) >= threshold:
            rec_streak += 1
        else:
            break
    latest_pct = round((float(scoped[-1]["ratio"]) / active_base) * 100.0) if active_base > 0 else 100
    if reset_changed:
        return {"baseline_ratio": p80_ref, "frozen_alert_ratio": None, "alert_active": False, "capacity_reset_date": capacity_reset_date, "qualifying_days_count": len(scoped), "latest_ratio_pct": latest_pct, "summary": f"Monitoring reset · {latest_pct}%"}
    if not prev_alert and low_streak >= 3:
        return {"baseline_ratio": p80_ref, "frozen_alert_ratio": p80_ref, "alert_active": True, "alert_since_date": str(tail[0].get("date_iso")), "capacity_reset_date": capacity_reset_date, "qualifying_days_count": len(scoped), "latest_ratio_pct": latest_pct, "summary": f"Output down {max(0, 100 - latest_pct)}% across 3 clear days"}
    if prev_alert and rec_streak >= 3:
        return {"baseline_ratio": p80_ref, "frozen_alert_ratio": None, "alert_active": False, "capacity_reset_date": capacity_reset_date, "qualifying_days_count": len(scoped), "latest_ratio_pct": latest_pct, "summary": f"Recovered · {latest_pct}%"}
    if prev_alert:
        return {**prev_st, "qualifying_days_count": len(scoped), "latest_ratio_pct": latest_pct, "summary": f"Degraded ({latest_pct}% of frozen baseline)"}
    return {"baseline_ratio": p80_ref, "frozen_alert_ratio": None, "alert_active": False, "capacity_reset_date": capacity_reset_date, "qualifying_days_count": len(scoped), "latest_ratio_pct": latest_pct, "summary": f"Healthy · {latest_pct}%"}


def normalize_timed_command(raw: dict[str, Any], now_ms: int, actor: str = "Family") -> dict[str, Any]:
    from .brain import is_valid_entity_id

    if not isinstance(raw, dict):
        raise ValueError("Timed command must be an object")
    eid = str(raw.get("entity_id") or "").strip().lower()
    if not is_valid_entity_id(eid) or len(eid) > 128:
        raise ValueError("Invalid entity_id")
    domain = eid.split(".", 1)[0]
    if domain not in ALLOWED_TIMED_DOMAINS:
        raise ValueError(f"Domain {domain!r} not allowed for timed commands")
    allowed_svcs = ALLOWED_TIMED_SERVICES_BY_DOMAIN[domain]
    dur = max(10, min(86_400, int(raw.get("duration_sec") or 600)))
    action = str(raw.get("action_service") or "turn_on").strip().lower()[:48]
    revert = str(raw.get("revert_service") or "turn_off").strip().lower()[:48]
    if action not in allowed_svcs or revert not in allowed_svcs:
        raise ValueError(f"Service not allowed for domain {domain!r}")
    out: dict[str, Any] = {
        "entity_id": eid,
        "domain": domain,
        "action_service": action,
        "revert_service": revert,
        "duration_sec": dur,
        "armed_at_ms": int(now_ms),
        "expires_at_ms": int(now_ms) + dur * 1000,
        "armed_by": str(actor or "Family")[:64],
    }
    raw_revert_data = raw.get("revert_data")
    if domain == "climate" and isinstance(raw_revert_data, dict):
        allowed_modes = {"off", "cool", "heat", "heat_cool", "auto", "dry", "fan_only"}
        revert_data: dict[str, Any] = {}
        mode_val = raw_revert_data.get("hvac_mode")
        if isinstance(mode_val, str) and mode_val.strip().lower() in allowed_modes:
            revert_data["hvac_mode"] = mode_val.strip().lower()
        temp_val = raw_revert_data.get("temperature")
        if isinstance(temp_val, (int, float)) and not isinstance(temp_val, bool):
            tf = float(temp_val)
            if math.isfinite(tf) and -10.0 <= tf <= 120.0:
                revert_data["temperature"] = tf
        if revert_data:
            out["revert_data"] = revert_data
    return out


async def execute_due_timed_command(hass: Any, tc: dict[str, Any]) -> None:
    domain = tc["domain"]
    eid = tc["entity_id"]
    revert_svc = tc["revert_service"]
    revert_data = dict(tc.get("revert_data") or {})
    if domain == "climate":
        if revert_svc == "turn_off" or revert_data.get("hvac_mode") == "off":
            try:
                await hass.services.async_call("climate", "turn_off", {"entity_id": eid}, blocking=False)
            except Exception:
                await hass.services.async_call(
                    "climate", "set_hvac_mode", {"entity_id": eid, "hvac_mode": "off"}, blocking=False
                )
            return
        mode = revert_data.get("hvac_mode")
        if revert_svc == "set_hvac_mode" and mode:
            await hass.services.async_call(
                "climate", "set_hvac_mode", {"entity_id": eid, "hvac_mode": mode}, blocking=False
            )
            if "temperature" in revert_data and mode not in ("off", "dry", "fan_only"):
                await hass.services.async_call(
                    "climate",
                    "set_temperature",
                    {"entity_id": eid, "temperature": revert_data["temperature"]},
                    blocking=False,
                )
            return
    await hass.services.async_call(domain, revert_svc, {"entity_id": eid}, blocking=False)


def evaluate_timed_commands(entries: dict[str, Any], now_ms: int) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    due: list[dict[str, Any]] = []
    keep: dict[str, Any] = {}
    for eid, item in (entries or {}).items():
        if not isinstance(item, dict):
            continue
        if int(item.get("expires_at_ms") or 0) <= now_ms:
            due.append(dict(item))
        else:
            keep[eid] = dict(item)
    return keep, due


def _is_victim_active(st: dict[str, Any]) -> bool:
    if bool(st.get("on")):
        return True
    mode = str(st.get("mode") or "").strip().lower()
    return bool(mode) and mode not in ("off", "unavailable", "unknown")


def evaluate_load_shedding(
    config: dict[str, Any],
    grid_import_w: float | None,
    now_ms: int,
    holds: dict[str, Any],
    active_entities: dict[str, dict[str, Any]],
) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    if not config.get("enabled") or grid_import_w is None or not math.isfinite(grid_import_w):
        return dict(holds or {}), []
    limit = max(1000.0, float(config.get("subscribed_power_w") or 12_000.0))
    shed_pct = max(50, min(100, int(config.get("shed_threshold_pct") or 90)))
    restore_pct = max(30, min(shed_pct - 5, int(config.get("restore_threshold_pct") or 78)))
    shed_at = limit * shed_pct / 100.0
    restore_at = limit * restore_pct / 100.0
    next_holds = {str(k): dict(v) for k, v in (holds or {}).items()}
    priority = [str(e) for e in (config.get("priority_entity_ids") or [])]
    cmds: list[dict[str, Any]] = []
    if grid_import_w >= shed_at:
        victim = next((eid for eid in priority if eid not in next_holds and _is_victim_active(active_entities.get(eid) or {})), None)
        if victim:
            st = active_entities.get(victim) or {}
            next_holds[victim] = {"entity_id": victim, "reason": "shed", "previous_mode": st.get("mode", ""), "previous_temp_c": st.get("temp_c"), "held_since_ms": now_ms}
            cmds.append({"entity_id": victim, "restore": False, "reason": f"Grid {int(grid_import_w)} W >= {int(shed_at)} W"})
    elif grid_import_w <= restore_at:
        restore_id = next((eid for eid in reversed(priority) if (next_holds.get(eid) or {}).get("reason") == "shed"), None)
        if restore_id:
            h = next_holds.pop(restore_id)
            cmds.append({"entity_id": restore_id, "restore": True, "target_mode": h.get("previous_mode"), "target_temp_c": h.get("previous_temp_c"), "reason": "Headroom restored"})
    return next_holds, cmds


def evaluate_open_window_holds(
    rules: list[dict[str, Any]],
    open_since_ms: dict[str, int],
    now_ms: int,
    holds: dict[str, Any],
    hvac_states: dict[str, dict[str, Any]],
) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    next_holds = {str(k): dict(v) for k, v in (holds or {}).items()}
    cmds: list[dict[str, Any]] = []
    # Aggregate across all enabled rules per HVAC entity so two rules never oscillate.
    agg: dict[str, dict[str, Any]] = {}
    for rule in rules or []:
        if not rule.get("enabled", True):
            continue
        delay_ms = max(10, int(rule.get("delay_sec") or 120)) * 1000
        contacts = [str(c) for c in (rule.get("contact_entity_ids") or [])]
        open_long = any(cid in open_since_ms and (now_ms - int(open_since_ms[cid])) >= delay_ms for cid in contacts)
        any_open = any(cid in open_since_ms for cid in contacts)
        label = str(rule.get("area_name") or rule.get("area_id") or "")
        for hvac in [str(h) for h in (rule.get("climate_entity_ids") or [])]:
            rec = agg.setdefault(hvac, {"open_long": False, "any_open": False, "label": label})
            rec["open_long"] = rec["open_long"] or open_long
            rec["any_open"] = rec["any_open"] or any_open
            if open_long and label:
                rec["label"] = label
    for hvac, rec in agg.items():
        cur = next_holds.get(hvac)
        if rec["open_long"] and cur is None:
            st = hvac_states.get(hvac) or {}
            mode = str(st.get("mode") or "")
            if mode and mode not in ("off", "unavailable", "unknown"):
                next_holds[hvac] = {"entity_id": hvac, "reason": "window", "previous_mode": mode, "previous_temp_c": st.get("temp_c"), "held_since_ms": now_ms}
                cmds.append({"entity_id": hvac, "restore": False, "reason": f"Window open in {rec['label']}"})
        elif not rec["any_open"] and cur and cur.get("reason") == "window":
            next_holds.pop(hvac, None)
            cmds.append({"entity_id": hvac, "restore": True, "target_mode": cur.get("previous_mode"), "target_temp_c": cur.get("previous_temp_c"), "reason": "Window closed"})
    return next_holds, cmds


def estimate_rc_thermal_envelope(samples: list[dict[str, Any]]) -> dict[str, Any]:
    """Fit simple 1-zone RC thermal time constant tau (hours) & HVAC gain (°C/kW·h) from observations."""
    drift_rates: list[float] = []
    gains: list[float] = []
    for s in samples or []:
        if not isinstance(s, dict):
            continue
        try:
            in_c = float(s["indoor_c"])
            out_c = float(s["outdoor_c"])
            next_c = float(s["next_indoor_c"])
            hvac_kw = float(s.get("hvac_kw") or 0.0)
            dt_h = float(s.get("dt_hours") or 0.5)
        except (KeyError, TypeError, ValueError):
            continue
        if not all(math.isfinite(x) for x in (in_c, out_c, next_c, hvac_kw, dt_h)) or dt_h <= 0.05:
            continue
        slope = (next_c - in_c) / dt_h
        delta_t = out_c - in_c
        if abs(hvac_kw) < 0.05 and abs(delta_t) >= 1.5 and delta_t * slope > 0:
            tau = delta_t / slope
            if 1.0 <= tau <= 96.0:
                drift_rates.append(tau)
        elif abs(hvac_kw) >= 0.3:
            gain = abs(slope) / abs(hvac_kw)
            if 0.05 <= gain <= 8.0:
                gains.append(gain)
    tau_hours = round(max(2.0, min(48.0, sum(drift_rates) / len(drift_rates))), 2) if drift_rates else 12.0
    gain_c_per_kw = round(max(0.2, min(4.0, sum(gains) / len(gains))), 2) if gains else 1.1
    return {
        "tau_hours": tau_hours,
        "gain_c_per_kw": gain_c_per_kw,
        "samples_used": len(drift_rates) + len(gains),
    }


def plan_energy_mpc_48step(config: dict[str, Any]) -> dict[str, Any]:
    """48 half-hour slot MPC co-optimizing HVAC, battery, EV departure, and hard fuse headroom."""
    cfg = config if isinstance(config, dict) else {}
    tariffs = list(cfg.get("tariff_by_slot") or [])
    solar = list(cfg.get("solar_kw_by_slot") or [])
    load = list(cfg.get("base_load_kw_by_slot") or [])
    fuse_limit_w = max(1000.0, float(cfg.get("fuse_limit_w") or 12_000.0))
    bat_cap_kwh = max(0.0, float(cfg.get("battery_capacity_kwh") or 10.0))
    soc_kwh = max(0.0, min(bat_cap_kwh, float(cfg.get("battery_soc_kwh") or bat_cap_kwh * 0.5)))
    ev_need_kwh = max(0.0, float(cfg.get("ev_target_kwh") or 0.0))
    ev_depart_slot = max(1, min(48, int(cfg.get("ev_depart_slot") or 16)))
    ev_power_kw = max(0.0, float(cfg.get("ev_power_kw") or 7.0))
    comfort_min = float(cfg.get("comfort_min_c") or 20.0)
    comfort_max = max(comfort_min + 0.5, float(cfg.get("comfort_max_c") or 24.0))
    indoor_c = float(cfg.get("indoor_c") or ((comfort_min + comfort_max) / 2.0))
    tau_h = max(2.0, float(cfg.get("tau_hours") or 12.0))
    gain_c_kw = max(0.2, float(cfg.get("gain_c_per_kw") or 1.1))
    outdoor = list(cfg.get("outdoor_c_by_slot") or [])

    valid_rates = [float(r) for r in tariffs if isinstance(r, (int, float)) and math.isfinite(r)]
    median_rate = sorted(valid_rates)[len(valid_rates) // 2] if valid_rates else 0.25
    slots: list[dict[str, Any]] = []
    projected_cost = 0.0
    baseline_cost = 0.0
    peak_clipped_w = 0.0
    ev_remaining = ev_need_kwh

    for i in range(48):
        rate = float(tariffs[i]) if i < len(tariffs) and isinstance(tariffs[i], (int, float)) else median_rate
        sol_kw = max(0.0, float(solar[i]) if i < len(solar) and isinstance(solar[i], (int, float)) else 0.0)
        base_kw = max(0.0, float(load[i]) if i < len(load) and isinstance(load[i], (int, float)) else 1.2)
        out_c = float(outdoor[i]) if i < len(outdoor) and isinstance(outdoor[i], (int, float)) else 22.0
        dt_h = 0.5
        baseline_grid_kw = max(0.0, base_kw - sol_kw)
        baseline_cost += baseline_grid_kw * dt_h * rate

        net_kw = base_kw - sol_kw
        headroom_kw = max(0.0, fuse_limit_w / 1000.0 - base_kw + sol_kw)
        ev_kw = 0.0
        bat_kw = 0.0  # +charge, -discharge
        hvac_kw = 0.0
        mode = "hold"

        if ev_remaining > 0.05 and i < ev_depart_slot and (sol_kw >= 1.5 or rate <= median_rate * 0.9 or (ev_depart_slot - i) * ev_power_kw * dt_h <= ev_remaining + 0.5):
            ev_kw = min(ev_power_kw, ev_remaining / dt_h, headroom_kw)
            ev_remaining = max(0.0, ev_remaining - ev_kw * dt_h)
            headroom_kw = max(0.0, headroom_kw - ev_kw)
            mode = "ev_charge"
        if sol_kw > base_kw + ev_kw and soc_kwh < bat_cap_kwh:
            chg = min(sol_kw - (base_kw + ev_kw), 5.0, (bat_cap_kwh - soc_kwh) / dt_h)
            bat_kw = chg
            soc_kwh = min(bat_cap_kwh, soc_kwh + chg * dt_h)
            if mode == "hold":
                mode = "solar_charge"
        elif rate >= median_rate * 1.25 and net_kw > 0.2 and soc_kwh > bat_cap_kwh * 0.15:
            dis = min(net_kw, 5.0, (soc_kwh - bat_cap_kwh * 0.15) / dt_h)
            bat_kw = -dis
            soc_kwh = max(0.0, soc_kwh - dis * dt_h)
            mode = "peak_discharge"

        # Simple 1-zone thermal mass update with pre-cooling/heating bias
        drift_c = ((out_c - indoor_c) / tau_h) * dt_h
        indoor_next = indoor_c + drift_c
        if indoor_next > comfort_max and headroom_kw >= 0.8:
            hvac_kw = min(2.0, headroom_kw)
            indoor_next -= hvac_kw * gain_c_kw * dt_h
        elif indoor_next < comfort_min and headroom_kw >= 0.8:
            hvac_kw = min(2.0, headroom_kw)
            indoor_next += hvac_kw * gain_c_kw * dt_h
        indoor_c = indoor_next

        total_grid_kw = max(0.0, base_kw + ev_kw + hvac_kw + bat_kw - sol_kw)
        if total_grid_kw * 1000.0 > fuse_limit_w:
            clipped = total_grid_kw * 1000.0 - fuse_limit_w
            peak_clipped_w = max(peak_clipped_w, clipped)
            total_grid_kw = fuse_limit_w / 1000.0
        projected_cost += total_grid_kw * dt_h * rate
        slots.append(
            {
                "slot": i,
                "mode": mode,
                "grid_kw": round(total_grid_kw, 2),
                "bat_kw": round(bat_kw, 2),
                "ev_kw": round(ev_kw, 2),
                "hvac_kw": round(hvac_kw, 2),
                "soc_pct": round((soc_kwh / bat_cap_kwh) * 100.0, 1) if bat_cap_kwh > 0 else 0.0,
                "indoor_c": round(indoor_c, 1),
            }
        )

    return {
        "slots": slots,
        "projected_cost": round(projected_cost, 2),
        "baseline_cost": round(baseline_cost, 2),
        "projected_savings": round(max(0.0, baseline_cost - projected_cost), 2),
        "peak_clipped_w": round(peak_clipped_w, 1),
        "ev_remaining_kwh": round(ev_remaining, 2),
    }


def replay_counterfactual_14d(daily_samples: list[dict[str, Any]], tariff: dict[str, Any]) -> dict[str, Any]:
    """Compare 14-day metered cost against counterfactual unshifted cost."""
    peak_r = float((tariff or {}).get("peak_rate") or 0.35)
    off_r = float((tariff or {}).get("off_peak_rate") or 0.18)
    exp_r = float((tariff or {}).get("export_rate") or 0.07)
    supply = float((tariff or {}).get("daily_supply") or 1.0)
    days = [d for d in (daily_samples or []) if isinstance(d, dict)][:14]
    if len(days) < 7:
        return {"days": len(days), "has_enough_data": False, "metered_cost": 0.0, "counterfactual_cost": 0.0, "saved_amount": 0.0}
    metered = 0.0
    counterfactual = 0.0
    shifted_kwh = 0.0
    for d in days:
        imp = max(0.0, float(d.get("import_kwh") or 0.0))
        exp = max(0.0, float(d.get("export_kwh") or 0.0))
        sh = max(0.0, float(d.get("shifted_kwh") or 0.0))
        shifted_kwh += sh
        metered += max(0.0, imp * off_r - exp * exp_r + supply)
        counterfactual += max(0.0, (imp + sh * 0.65) * peak_r * 0.6 + imp * off_r * 0.4 - exp * exp_r + supply)
    return {
        "days": len(days),
        "has_enough_data": True,
        "metered_cost": round(metered, 2),
        "counterfactual_cost": round(counterfactual, 2),
        "saved_amount": round(max(0.0, counterfactual - metered), 2),
        "shifted_kwh": round(shifted_kwh, 2),
    }
