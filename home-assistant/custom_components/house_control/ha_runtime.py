"""Home Assistant runtime helpers for House Control lighting schedules & smooth fades.

Kept separate from `__init__.py` to keep integration entrypoints concise while delegating
pure-Python scheduling & safety math to `light_schedules.py`.
"""

from __future__ import annotations

import asyncio
from datetime import datetime, timezone
import logging
import time
from typing import Any

from homeassistant.const import EVENT_CALL_SERVICE, EVENT_STATE_CHANGED
from homeassistant.core import Event, HomeAssistant, callback
from homeassistant.helpers import area_registry as ar, entity_registry as er
from homeassistant.util import dt as dt_util

from .light_schedules import (
    MINUTES_PER_DAY,
    build_fade_steps,
    capture_rescue_snapshot,
    clamp_kelvin_for_bulb,
    detect_manual_override,
    is_dst_repeated_fold,
    rescue_restore_payload,
    resolve_daily_window,
    should_apply_rescue,
    should_cancel_rescue_for_call,
    supports_transition,
)

_LOGGER = logging.getLogger(__name__)


def collect_light_candidates(hass: HomeAssistant) -> tuple[list[dict[str, Any]], dict[str, str]]:
    """Returns clean light candidates (filtering group wrappers & switch_as_x) and area->floor map."""
    ent_reg = er.async_get(hass)
    area_reg = ar.async_get(hass)
    floor_by_area: dict[str, str] = {}
    for area in area_reg.async_list_areas():
        if getattr(area, "floor_id", None):
            floor_by_area[area.id] = area.floor_id

    candidates: list[dict[str, Any]] = []
    for st in hass.states.async_all("light"):
        entry = ent_reg.async_get(st.entity_id)
        is_group = "entity_id" in st.attributes and isinstance(st.attributes["entity_id"], list)
        platform = getattr(entry, "platform", "") if entry else ""
        is_switch_wrapper = platform == "switch_as_x"
        candidates.append(
            {
                "entity_id": st.entity_id,
                "area_id": getattr(entry, "area_id", None) if entry else None,
                "is_group_wrapper": is_group,
                "is_switch_as_light": is_switch_wrapper,
                "supported_features": int(st.attributes.get("supported_features") or 0),
                "min_color_temp_kelvin": st.attributes.get("min_color_temp_kelvin"),
                "max_color_temp_kelvin": st.attributes.get("max_color_temp_kelvin"),
            }
        )
    return candidates, floor_by_area


def resolve_sun_minutes(hass: HomeAssistant, local_dt: datetime) -> tuple[int, int]:
    """Resolves today's local sunrise/sunset in minutes-since-midnight from `sun.sun`."""
    sun = hass.states.get("sun.sun")
    sunrise_min, sunset_min = 390, 1140
    if sun:
        for attr, fallback, target in (
            ("next_rising", 390, "rise"),
            ("next_setting", 1140, "set"),
        ):
            parsed = dt_util.parse_datetime(str(sun.attributes.get(attr) or ""))
            if parsed:
                loc = dt_util.as_local(parsed)
                mins = loc.hour * 60 + loc.minute
                if target == "rise":
                    sunrise_min = mins
                else:
                    sunset_min = mins
    return sunrise_min, sunset_min


class LightScheduleCoordinator:
    """Executes perceptual gamma ramps, listens for manual overrides, and guards brightness rescue."""

    def __init__(self, hass: HomeAssistant, state_holder: Any, save_cb: Any, notify_cb: Any, lock: asyncio.Lock) -> None:
        self._hass = hass
        self._state = state_holder
        self._save = save_cb
        self._notify = notify_cb
        self._lock = lock
        self._active_ramps: dict[str, asyncio.Task[None]] = {}
        self._ramp_tokens: dict[str, int] = {}
        self._next_ramp_token = 0
        self._expected: dict[str, dict[str, Any]] = {}
        self._fired_keys: dict[str, int] = {}
        self._schedule_mutated = False
        self._unsubs: list[Any] = []

    def pop_dirty_schedule_changes(self) -> bool:
        mutated = self._schedule_mutated
        self._schedule_mutated = False
        return mutated

    async def _persist_rescue_snapshot(self, entity_id: str, snap: dict[str, Any] | None) -> None:
        async with self._lock:
            self._state.set_rescue_snapshot(entity_id, snap)
            await self._save()
        self._notify(["rescue_lamps"])

    def start(self) -> None:
        self._unsubs.append(self._hass.bus.async_listen(EVENT_STATE_CHANGED, self._on_state_changed))
        self._unsubs.append(self._hass.bus.async_listen(EVENT_CALL_SERVICE, self._on_call_service))

    def stop(self) -> None:
        for unsub in self._unsubs:
            unsub()
        self._unsubs.clear()
        for task in list(self._active_ramps.values()):
            task.cancel()
        self._active_ramps.clear()

    @callback
    def _on_call_service(self, event: Event) -> None:
        data = event.data or {}
        if data.get("domain") != "light" or data.get("service") not in ("turn_on", "toggle"):
            return
        svc_data = data.get("service_data") or {}
        if not should_cancel_rescue_for_call(svc_data):
            return
        raw_targets = svc_data.get("entity_id")
        targets = raw_targets if isinstance(raw_targets, list) else ([raw_targets] if isinstance(raw_targets, str) else [])
        lamps = self._state.data.get("rescue_lamps") or {}
        for eid in targets:
            snap = lamps.get(eid)
            if snap is not None:
                updated = dict(snap)
                updated["expired_or_cancelled"] = True
                snap["expired_or_cancelled"] = True
                self._hass.async_create_task(self._persist_rescue_snapshot(eid, updated))

    @callback
    def _on_state_changed(self, event: Event) -> None:
        entity_id = event.data.get("entity_id") or ""
        if not entity_id.startswith("light."):
            return
        new_st = event.data.get("new_state")
        old_st = event.data.get("old_state")
        if new_st is None or old_st is None:
            return
        now_ms = int(time.time() * 1000)

        # #2 Manual override detection while a perceptual fade ramp is active
        exp = self._expected.get(entity_id)
        if exp and (now_ms - exp.get("written_ms", 0)) > 900:
            obs_bri = new_st.attributes.get("brightness")
            obs_pct = int(round(float(obs_bri) * 100.0 / 255.0)) if isinstance(obs_bri, int | float) else None
            obs_kelvin = new_st.attributes.get("color_temp_kelvin")
            if detect_manual_override(
                exp["brightness_pct"],
                new_st.state == "on",
                obs_pct,
                expected_kelvin=exp.get("kelvin"),
                observed_kelvin=int(obs_kelvin) if isinstance(obs_kelvin, int | float) else None,
                expected_fade_down=bool(exp.get("fade_down")),
            ):
                task = self._active_ramps.pop(entity_id, None)
                self._expected.pop(entity_id, None)
                if task:
                    task.cancel()

        # #1 Rescue off-dwell tracking + off -> on restoration (never mutate shared state outside self._lock)
        lamps = self._state.data.get("rescue_lamps") or {}
        snap = lamps.get(entity_id)
        if not snap:
            return
        if old_st.state == "on" and new_st.state == "off":
            updated = dict(snap)
            updated["off_at_ms"] = now_ms
            self._hass.async_create_task(self._persist_rescue_snapshot(entity_id, updated))
        elif old_st.state == "off" and new_st.state == "on" and should_apply_rescue(snap, now_ms):
            payload = rescue_restore_payload(snap)
            self._hass.async_create_task(self._persist_rescue_snapshot(entity_id, None))
            payload["entity_id"] = entity_id
            self._hass.async_create_task(self._hass.services.async_call("light", "turn_on", payload, blocking=False))

    async def execute_schedule(self, schedule: dict[str, Any], phase: str, *, dry_run: bool = False) -> dict[str, Any]:
        from .light_schedules import resolve_target_entities

        candidates, floor_by_area = collect_light_candidates(self._hass)
        targets = resolve_target_entities(schedule, candidates, floor_by_area)
        shadow = dry_run or bool(schedule.get("shadow_mode", False))
        eids = [t["entity_id"] for t in targets]
        now_ms = int(time.time() * 1000)

        log_entry = {
            "timestamp_ms": now_ms,
            "rule_id": schedule["id"],
            "rule_name": schedule["name"],
            "action": phase,
            "entity_ids": eids,
            "shadow_only": shadow,
            "detail": f"{'Shadow' if shadow else 'Applied'} {phase} -> {len(eids)} light(s)",
        }
        rescue_updates: list[tuple[str, dict[str, Any]]] = []
        rescue_on = bool(schedule.get("rescue_enabled", True))
        if not shadow and phase == "off" and rescue_on:
            for cand in targets:
                eid = cand["entity_id"]
                st = self._hass.states.get(eid)
                if st and st.state == "on":
                    snap = capture_rescue_snapshot(eid, st.state, dict(st.attributes), now_ms)
                    if snap:
                        rescue_updates.append((eid, snap))

        async with self._lock:
            self._state.append_schedule_log(log_entry, now_ms)
            for eid, snap in rescue_updates:
                self._state.set_rescue_snapshot(eid, snap, now_ms)
            await self._save()
        notify_sections = ["light_schedules", "rescue_lamps"] if rescue_updates else ["light_schedules"]
        self._notify(notify_sections)
        if shadow or not eids:
            return {"ok": True, "shadow": shadow, "targets": eids}

        trans = schedule.get("transition") or {}
        smooth = bool(trans.get("smooth", False))
        dur_sec = int(trans.get("duration_sec") or 0)
        target_bri = 0 if phase == "off" else int(schedule.get("brightness_pct") or 80)
        kelvin_req = schedule.get("color_temp_kelvin")

        for cand in targets:
            eid = cand["entity_id"]
            st = self._hass.states.get(eid)
            cur_bri_raw = st.attributes.get("brightness") if st else None
            cur_pct = int(round(float(cur_bri_raw) * 100.0 / 255.0)) if (st and st.state == "on" and isinstance(cur_bri_raw, int | float)) else (100 if (st and st.state == "on") else 0)

            # Cancel prior fade on same entity (smooth hand-off)
            prev = self._active_ramps.pop(eid, None)
            if prev:
                prev.cancel()

            clamped_k = clamp_kelvin_for_bulb(int(kelvin_req), cand) if kelvin_req is not None else None
            if smooth and dur_sec >= 15:
                self._next_ramp_token += 1
                tok = self._next_ramp_token
                self._ramp_tokens[eid] = tok
                self._active_ramps[eid] = self._hass.async_create_task(
                    self._run_gamma_ramp(eid, cur_pct, target_bri, dur_sec, clamped_k, supports_transition(cand["supported_features"]), tok)
                )
            else:
                if target_bri <= 0:
                    await self._hass.services.async_call("light", "turn_off", {"entity_id": eid}, blocking=False)
                else:
                    svc: dict[str, Any] = {"entity_id": eid, "brightness_pct": target_bri}
                    if clamped_k is not None:
                        svc["color_temp_kelvin"] = clamped_k
                    if dur_sec > 0 and supports_transition(cand["supported_features"]):
                        svc["transition"] = min(60, dur_sec)
                    await self._hass.services.async_call("light", "turn_on", svc, blocking=False)
        return {"ok": True, "shadow": False, "targets": eids}

    async def _run_gamma_ramp(
        self, entity_id: str, start_pct: int, target_pct: int, duration_sec: int, kelvin: int | None, allow_transition: bool, token: int
    ) -> None:
        steps = build_fade_steps(start_pct, target_pct, duration_sec)
        prev_offset = 0
        fade_down = target_pct < start_pct
        try:
            for s in steps:
                wait_s = max(0.5, float(s["offset_sec"] - prev_offset))
                prev_offset = s["offset_sec"]
                await asyncio.sleep(wait_s)
                if self._ramp_tokens.get(entity_id) != token:
                    return
                now_ms = int(time.time() * 1000)
                if s["omit_transition_on_off"] or s["brightness_pct"] <= 0:
                    self._expected.pop(entity_id, None)
                    # LIFX / WiZ off-bounce guard: omit transition on final turn_off
                    await self._hass.services.async_call("light", "turn_off", {"entity_id": entity_id}, blocking=False)
                else:
                    self._expected[entity_id] = {
                        "brightness_pct": s["brightness_pct"],
                        "kelvin": kelvin,
                        "fade_down": fade_down,
                        "written_ms": now_ms,
                    }
                    svc: dict[str, Any] = {"entity_id": entity_id, "brightness_pct": s["brightness_pct"]}
                    if kelvin is not None and s["step"] == 1:
                        svc["color_temp_kelvin"] = kelvin
                    if allow_transition:
                        svc["transition"] = max(1, min(10, int(round(wait_s))))
                    await self._hass.services.async_call("light", "turn_on", svc, blocking=False)
        finally:
            if self._ramp_tokens.get(entity_id) == token:
                self._active_ramps.pop(entity_id, None)
                self._expected.pop(entity_id, None)

    async def evaluate_tick(self, now_dt: datetime) -> list[tuple[dict[str, Any], str]]:
        """Checks due light schedule start/auto-off triggers with DST fold == 1 deduplication."""
        local_dt = dt_util.as_local(now_dt)
        sunrise_min, sunset_min = resolve_sun_minutes(self._hass, local_dt)
        minute_of_day = local_dt.hour * 60 + local_dt.minute
        weekday = local_dt.weekday()
        slot_stamp = local_dt.strftime("%Y%m%d%H%M")
        epoch_min = int(local_dt.timestamp() // 60)
        due: list[tuple[dict[str, Any], str]] = []

        for sched in self._state.data.get("light_schedules") or []:
            if not sched.get("enabled", True):
                continue
            sid = sched.get("id")
            if not sid:
                continue
            start_min, off_min, overnight = resolve_daily_window(sched, sunrise_min, sunset_min)
            ovr = sched.get("override_next_epoch_min")
            on_due = False
            days = sched.get("days") or list(range(7))
            if ovr is not None:
                on_due = epoch_min == int(ovr)
            elif weekday in days and minute_of_day == start_min:
                on_due = True
            off_day = (weekday - 1) % 7 if overnight else weekday
            off_due = off_min is not None and off_day in days and minute_of_day == off_min

            for phase, matched in (("on", on_due), ("off", off_due)):
                if not matched:
                    continue
                dedupe_key = f"{sid}:{phase}:{slot_stamp}"
                if is_dst_repeated_fold(local_dt) and dedupe_key in self._fired_keys:
                    continue
                if dedupe_key in self._fired_keys:
                    continue
                self._fired_keys[dedupe_key] = epoch_min
                if len(self._fired_keys) > 400:
                    cutoff_min = epoch_min - 120
                    self._fired_keys = {k: v for k, v in self._fired_keys.items() if v >= cutoff_min}
                    if len(self._fired_keys) > 400:
                        oldest = sorted(self._fired_keys.items(), key=lambda kv: kv[1])[:-200]
                        for k, _ in oldest:
                            self._fired_keys.pop(k, None)
                skip = sched.get("skip_mode") or "none"
                if (phase == "on" and skip == "cycle") or (phase == "off" and skip == "off_only"):
                    sched["skip_mode"] = "none"
                    self._schedule_mutated = True
                    continue
                if phase == "on" and ovr is not None:
                    sched["override_next_epoch_min"] = None
                    self._schedule_mutated = True
                due.append((sched, phase))
        return due
