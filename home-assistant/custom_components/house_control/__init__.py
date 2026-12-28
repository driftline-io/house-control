"""House Control always-on Home Assistant integration."""

from __future__ import annotations

import asyncio
from datetime import timedelta
import logging
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.event import async_track_time_interval
from homeassistant.helpers.storage import Store

from .brain import (
    ALLOWED_PROMISE_DOMAINS,
    ALLOWED_THERMOSTAT_SWITCH_DOMAINS,
    evaluate_thermostat,
    extract_promise_calls,
    is_promise_due,
)
from .const import BRAIN_TICK_INTERVAL_SEC, DOMAIN, STORAGE_KEY, STORAGE_VERSION
from .ha_runtime import LightScheduleCoordinator
from .push_hub import HouseControlPushHub
from .store import HouseControlState
from .websocket_api import async_register_websocket

_LOGGER = logging.getLogger(__name__)


async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    """Set up House Control from a config entry."""
    store = Store(hass, STORAGE_VERSION, STORAGE_KEY)
    raw = await store.async_load()
    state = HouseControlState(raw)
    lock = asyncio.Lock()
    push_hub = HouseControlPushHub()

    def _notify(changed_keys: list[str]) -> None:
        delta = push_hub.publish(state.data, changed_keys)
        hass.bus.async_fire(
            "house_control_changed",
            {
                "version": delta["version"],
                "updated_at_ms": delta["updated_at_ms"],
                "changed": delta["changed"],
            },
        )

    async def _save() -> None:
        await store.async_save(state.data)

    light_coord = LightScheduleCoordinator(hass, state, _save, _notify, lock)
    light_coord.start()

    async def _tick(_now: Any) -> None:
        pending_calls: list[tuple[str, str, dict[str, Any]]] = []
        changed_keys: list[str] = []
        due_schedules: list[tuple[dict[str, Any], str]] = []
        async with lock:
            if state.prune_expired_claims():
                changed_keys.append("appliance_claims")
            all_states = {
                st.entity_id: {
                    "state": st.state,
                    "last_changed": st.last_changed.timestamp(),
                    "attributes": dict(st.attributes),
                }
                for st in hass.states.async_all()
            }

            # 1. Virtual Thermostat safety guard
            for vt in state.data.get("thermostats") or []:
                sw_id = str(vt.get("switch_entity_id") or vt.get("switchEntityId") or "")
                temp_id = str(vt.get("temp_sensor_entity_id") or vt.get("tempSensorEntityId") or "")
                if not sw_id or "." not in sw_id:
                    continue
                domain = sw_id.split(".", 1)[0]
                if domain not in ALLOWED_THERMOSTAT_SWITCH_DOMAINS:
                    continue
                sw_obj = all_states.get(sw_id)
                if not sw_obj or sw_obj["state"] in ("unavailable", "unknown"):
                    continue
                temp_obj = all_states.get(temp_id)
                temp_val: float | None = None
                if temp_obj and temp_obj["state"] not in ("unavailable", "unknown"):
                    raw_t = temp_obj["attributes"].get("current_temperature", temp_obj["state"])
                    try:
                        temp_val = float(raw_t)
                    except (TypeError, ValueError):
                        temp_val = None
                action = evaluate_thermostat(vt, sw_obj["state"], sw_obj["last_changed"], temp_val)
                if action:
                    pending_calls.append((domain, action, {"entity_id": sw_id}))

            # 2. One-Off Promises (always remove due promises so a missing id never loops)
            kept_promises: list[dict[str, Any]] = []
            for p in list(state.data.get("promises") or []):
                if not is_promise_due(p, all_states):
                    kept_promises.append(p)
                    continue
                try:
                    calls = extract_promise_calls(p)
                except ValueError as err:
                    _LOGGER.warning("Skipping invalid promise %s: %s", p.get("id"), err)
                    calls = []
                for call in calls:
                    domain = call.get("domain")
                    service = call.get("service")
                    entity_id = call.get("entity_id")
                    data = dict(call.get("data") or {})
                    if entity_id:
                        data["entity_id"] = entity_id
                    if domain in ALLOWED_PROMISE_DOMAINS and service:
                        pending_calls.append((domain, service, data))
            if len(kept_promises) != len(state.data.get("promises") or []):
                state.data["promises"] = kept_promises
                state._bump()
                changed_keys.append("promises")

            due_schedules = await light_coord.evaluate_tick(_now)
            if changed_keys:
                await _save()

        if changed_keys:
            _notify(changed_keys)

        for domain, service, data in pending_calls:
            await hass.services.async_call(domain, service, data, blocking=False)
        for sched, phase in due_schedules:
            await light_coord.execute_schedule(sched, phase)

    async def _trigger_schedule(schedule_id: str, phase: str = "on", dry_run: bool = False) -> dict[str, Any]:
        target = next((s for s in (state.data.get("light_schedules") or []) if s.get("id") == schedule_id), None)
        if not target:
            return {"ok": False, "error": "Schedule not found"}
        return await light_coord.execute_schedule(target, phase, dry_run=dry_run)

    unsub = async_track_time_interval(hass, _tick, timedelta(seconds=BRAIN_TICK_INTERVAL_SEC))
    hass.data[DOMAIN] = {
        "state": state,
        "save": _save,
        "notify": _notify,
        "push_hub": push_hub,
        "unsub": unsub,
        "lock": lock,
        "light_coord": light_coord,
        "trigger_schedule": _trigger_schedule,
    }
    async_register_websocket(hass)
    _LOGGER.info("House Control brain integration initialized (version=%s)", state.data.get("version"))
    return True


async def async_unload_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    """Unload House Control config entry."""
    runtime = hass.data.pop(DOMAIN, None)
    if runtime and runtime.get("light_coord"):
        runtime["light_coord"].stop()
    if runtime and runtime.get("unsub"):
        runtime["unsub"]()
    return True
