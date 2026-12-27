"""House Control always-on Home Assistant integration."""

from __future__ import annotations

from datetime import timedelta
import logging
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.event import async_track_time_interval
from homeassistant.helpers.storage import Store

from .brain import evaluate_thermostat, is_promise_due
from .const import BRAIN_TICK_INTERVAL_SEC, DOMAIN, STORAGE_KEY, STORAGE_VERSION
from .store import HouseControlState
from .websocket_api import async_register_websocket

_LOGGER = logging.getLogger(__name__)


async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    """Set up House Control from a config entry."""
    store = Store(hass, STORAGE_VERSION, STORAGE_KEY)
    raw = await store.async_load()
    state = HouseControlState(raw)

    async def _save() -> None:
        await store.async_save(state.data)

    async def _tick(_now: Any) -> None:
        changed = state.prune_expired_claims()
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
            sw_id = vt.get("switch_entity_id", "")
            temp_id = vt.get("temp_sensor_entity_id", "")
            if not sw_id:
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
                domain = sw_id.split(".", 1)[0]
                await hass.services.async_call(domain, action, {"entity_id": sw_id}, blocking=False)

        # 2. One-Off Promises
        for p in list(state.data.get("promises") or []):
            if not is_promise_due(p, all_states):
                continue
            for call in p.get("calls") or []:
                domain = call.get("domain")
                service = call.get("service")
                entity_id = call.get("entity_id")
                data = dict(call.get("data") or {})
                if entity_id:
                    data["entity_id"] = entity_id
                if domain and service:
                    await hass.services.async_call(domain, service, data, blocking=False)
            if p.get("id") and state.remove_promise(p["id"]):
                changed = True

        if changed:
            await _save()

    unsub = async_track_time_interval(hass, _tick, timedelta(seconds=BRAIN_TICK_INTERVAL_SEC))
    hass.data[DOMAIN] = {"state": state, "save": _save, "unsub": unsub}
    async_register_websocket(hass)
    _LOGGER.info("House Control brain integration initialized (version=%s)", state.data.get("version"))
    return True


async def async_unload_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    """Unload House Control config entry."""
    runtime = hass.data.pop(DOMAIN, None)
    if runtime and runtime.get("unsub"):
        runtime["unsub"]()
    return True
