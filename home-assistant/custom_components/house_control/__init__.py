"""House Control always-on Home Assistant integration."""

from __future__ import annotations

import asyncio
from datetime import timedelta
import logging
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.const import EVENT_HOMEASSISTANT_STARTED
from homeassistant.core import HomeAssistant
from homeassistant.helpers.dispatcher import async_dispatcher_send
from homeassistant.helpers.event import async_track_time_interval
from homeassistant.helpers.storage import Store

from .brain import (
    ALLOWED_PROMISE_DOMAINS,
    ALLOWED_THERMOSTAT_SWITCH_DOMAINS,
    evaluate_thermostat,
    extract_promise_calls,
    is_promise_due,
)
from .const import (
    BRAIN_TICK_INTERVAL_SEC,
    DOMAIN,
    PLATFORMS,
    SIGNAL_PANEL_UPDATED,
    SIGNAL_PRESENCE_UPDATED,
    STORAGE_KEY,
    STORAGE_VERSION,
)
from .ha_runtime import LightScheduleCoordinator
from .push_hub import HouseControlPushHub
from .repairs import async_sync_repairs
from .store import HouseControlState
from .tv_rooms import TvRoomManager
from .websocket_api import SentinelGrafanaWebhookView, async_register_websocket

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
        if "wall_panels" in changed_keys:
            async_dispatcher_send(hass, SIGNAL_PANEL_UPDATED)
        if "presence_state" in changed_keys:
            async_dispatcher_send(hass, SIGNAL_PRESENCE_UPDATED)

    async def _save() -> None:
        await store.async_save(state.data)

    light_coord = LightScheduleCoordinator(hass, state, _save, _notify, lock)
    light_coord.start()
    tv_manager = TvRoomManager(
        call_service=lambda d, s, data: hass.services.async_call(d, s, data, blocking=False),
        get_state=lambda eid: (
            (lambda st: {"state": st.state, "attributes": dict(st.attributes)} if st else None)(hass.states.get(eid))
        ),
    )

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
                        parsed_temp = float(raw_t)
                        temp_val = parsed_temp if __import__("math").isfinite(parsed_temp) else None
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
            if light_coord.pop_dirty_schedule_changes():
                state._bump()
                changed_keys.append("light_schedules")
            due_sleep_rooms = state.pop_due_tv_sleep_timers()
            if due_sleep_rooms:
                changed_keys.append("tv_sleep_timers")
            due_timed = state.pop_due_timed_commands()
            if due_timed:
                changed_keys.append("timed_commands")
            if changed_keys:
                await _save()

        if changed_keys:
            _notify(changed_keys)

        for tc in due_timed:
            try:
                await hass.services.async_call(tc["domain"], tc["revert_service"], {"entity_id": tc["entity_id"]}, blocking=False)
            except Exception as err:
                _LOGGER.warning("Timed command revert failed for %s: %s", tc.get("entity_id"), err)

        for rid in due_sleep_rooms:
            room_obj = next((r for r in (state.data.get("tv_rooms") or {}).get("rooms") or [] if r.get("room_id") == rid), None)
            if room_obj:
                try:
                    await tv_manager.power_off_room(room_obj)
                except Exception as err:
                    _LOGGER.warning("TV sleep timer power off failed for %s: %s", rid, err)

        for domain, service, data in pending_calls:
            try:
                await hass.services.async_call(domain, service, data, blocking=False)
            except Exception as err:
                _LOGGER.warning("Tick service call %s.%s failed: %s", domain, service, err)
        for sched, phase in due_schedules:
            try:
                await light_coord.execute_schedule(sched, phase)
            except Exception as err:
                _LOGGER.warning("Light schedule %s (%s) execution failed: %s", sched.get("id"), phase, err)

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
        "tv_manager": tv_manager,
        "trigger_schedule": _trigger_schedule,
    }
    async_register_websocket(hass)
    if getattr(hass, "http", None) is not None and not hass.data.get("_house_control_http_registered"):
        hass.http.register_view(SentinelGrafanaWebhookView())
        hass.data["_house_control_http_registered"] = True
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)

    async def _run_repairs_audit(_event: Any = None) -> None:
        await async_sync_repairs(hass, state.data)

    bus_unsubs = [
        hass.bus.async_listen_once(EVENT_HOMEASSISTANT_STARTED, lambda ev: hass.async_create_task(_run_repairs_audit(ev))),
        hass.bus.async_listen("entity_registry_updated", lambda ev: hass.async_create_task(_run_repairs_audit(ev))),
        hass.bus.async_listen("area_registry_updated", lambda ev: hass.async_create_task(_run_repairs_audit(ev))),
    ]
    hass.data[DOMAIN]["bus_unsubs"] = bus_unsubs
    if getattr(hass, "is_running", False):
        await async_sync_repairs(hass, state.data)
    _LOGGER.info("House Control brain integration initialized (version=%s)", state.data.get("version"))
    return True


async def async_unload_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    """Unload House Control config entry."""
    unload_ok = await hass.config_entries.async_unload_platforms(entry, PLATFORMS)
    runtime = hass.data.pop(DOMAIN, None)
    if runtime and runtime.get("light_coord"):
        runtime["light_coord"].stop()
    if runtime and runtime.get("unsub"):
        runtime["unsub"]()
    for b_unsub in (runtime or {}).get("bus_unsubs", []):
        b_unsub()
    return unload_ok
