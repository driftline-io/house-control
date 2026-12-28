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
            cur = load_states.get(eid, {})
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
        if rt.get("granted") and isinstance(live_w, int | float) and float(live_w) > 20.0:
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
        deficit = (pool < -tol) or (has_bat and smooth_bal < 0.0)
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
    eid = str(raw.get("entity_id") or "").strip()
    if "." not in eid or len(eid) > 128:
        raise ValueError("Invalid entity_id")
    domain = eid.split(".", 1)[0]
    if domain not in ALLOWED_TIMED_DOMAINS:
        raise ValueError(f"Domain {domain!r} not allowed for timed commands")
    dur = max(10, min(86_400, int(raw.get("duration_sec") or 600)))
    action = str(raw.get("action_service") or "turn_on").strip()[:48]
    revert = str(raw.get("revert_service") or "turn_off").strip()[:48]
    return {
        "entity_id": eid,
        "domain": domain,
        "action_service": action,
        "revert_service": revert,
        "duration_sec": dur,
        "armed_at_ms": int(now_ms),
        "expires_at_ms": int(now_ms) + dur * 1000,
        "armed_by": str(actor or "Family")[:64],
    }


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
        victim = next((eid for eid in priority if eid not in next_holds and bool((active_entities.get(eid) or {}).get("on"))), None)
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
    for rule in rules or []:
        if not rule.get("enabled", True):
            continue
        delay_ms = max(10, int(rule.get("delay_sec") or 120)) * 1000
        contacts = [str(c) for c in (rule.get("contact_entity_ids") or [])]
        open_long = any(cid in open_since_ms and (now_ms - int(open_since_ms[cid])) >= delay_ms for cid in contacts)
        any_open = any(cid in open_since_ms for cid in contacts)
        for hvac in [str(h) for h in (rule.get("climate_entity_ids") or [])]:
            cur = next_holds.get(hvac)
            if open_long and cur is None:
                st = hvac_states.get(hvac) or {}
                mode = str(st.get("mode") or "")
                if mode and mode != "off":
                    next_holds[hvac] = {"entity_id": hvac, "reason": "window", "previous_mode": mode, "previous_temp_c": st.get("temp_c"), "held_since_ms": now_ms}
                    cmds.append({"entity_id": hvac, "restore": False, "reason": f"Window open in {rule.get('area_name') or rule.get('area_id')}"})
            elif not any_open and cur and cur.get("reason") == "window":
                next_holds.pop(hvac, None)
                cmds.append({"entity_id": hvac, "restore": True, "target_mode": cur.get("previous_mode"), "target_temp_c": cur.get("previous_temp_c"), "reason": "Window closed"})
    return next_holds, cmds
