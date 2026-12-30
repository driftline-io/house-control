"""House Control always-on Home Assistant integration."""

from __future__ import annotations

import asyncio
from datetime import timedelta
import json as _json
import logging
import math
import time as _time
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.const import EVENT_HOMEASSISTANT_STARTED
from homeassistant.core import HomeAssistant
from homeassistant.helpers.dispatcher import async_dispatcher_send
from homeassistant.helpers.event import async_track_time_interval
from homeassistant.helpers.storage import Store

from .alert_calls import AlertCallManager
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
from .device_pairing import DevicePairingManager
from .energy_arbiter import evaluate_load_shedding, evaluate_surplus_arbiter
from .ha_runtime import LightScheduleCoordinator
from .ledger import EventLedger
from .magic_pass import MagicPassSessionStore
from .push_hub import HouseControlPushHub
from .push_security import async_is_safe_push_endpoint, encrypt_unified_push_envelope
from .repairs import async_sync_repairs
from .state_tx import CoalescedStoreSaver
from .store import HouseControlState, is_user_allowed
from .tv_rooms import TvRoomManager
from .websocket_api import (
    AlertCallSnapshotView,
    DevicePairingExchangeView,
    MagicPassCookieActionView,
    MagicPassPortalSessionView,
    MagicPassPortalView,
    SentinelGrafanaWebhookView,
    _resolve_entity_area_id,
    async_register_websocket,
)

_LOGGER = logging.getLogger(__name__)


async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    """Set up House Control from a config entry."""
    store = Store(hass, STORAGE_VERSION, STORAGE_KEY)
    raw = await store.async_load()
    state = HouseControlState(raw)
    saver = CoalescedStoreSaver(store, state)
    lock = asyncio.Lock()
    push_hub = HouseControlPushHub()
    ledger = EventLedger(hass.config.path(".storage/house_control_ledger.db"))
    pass_sessions = MagicPassSessionStore()

    def _notify(changed_keys: list[str]) -> None:
        delta = push_hub.publish(state.data, changed_keys)

        def _append_ledger() -> None:
            try:
                ledger.append(
                    kind="mutation",
                    actor="ha_brain",
                    entity_id=",".join(changed_keys[:4]),
                    status="ok",
                    detail={"changed": changed_keys, "version": delta["version"]},
                )
            except Exception as err:
                _LOGGER.warning("EventLedger append failed: %s", err)

        if hasattr(hass, "async_add_executor_job") and hasattr(hass, "async_create_task"):
            hass.async_create_task(hass.async_add_executor_job(_append_ledger))
        else:
            _append_ledger()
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

    light_coord = LightScheduleCoordinator(hass, state, saver.async_save, _notify, lock)
    light_coord.start()
    tv_manager = TvRoomManager(
        call_service=lambda d, s, data: hass.services.async_call(d, s, data, blocking=False),
        get_state=lambda eid: (
            (lambda st: {"state": st.state, "attributes": dict(st.attributes)} if st else None)(hass.states.get(eid))
        ),
    )
    pairing_manager = DevicePairingManager(hass, state, saver.async_save_immediate, _notify, lock=lock)

    async def _send_unified_push(device: dict[str, Any], envelope: dict[str, Any]) -> bool:
        endpoint = str(device.get("push_endpoint") or "").strip()
        secret = str(device.get("push_secret") or "").strip()
        e2e_key = str(device.get("push_e2e_key") or "").strip()
        if not endpoint or len(secret) < 16:
            return False
        if not await async_is_safe_push_endpoint(endpoint):
            _LOGGER.warning("Blocked unsafe UnifiedPush endpoint")
            return False
        payload = dict(envelope)
        payload["secret"] = secret
        if e2e_key:
            try:
                body_text = encrypt_unified_push_envelope(payload, e2e_key)
            except Exception as err:
                _LOGGER.warning("UnifiedPush E2E encryption failed (failing closed): %s", err)
                return False
        else:
            body_text = _json.dumps(payload, separators=(",", ":"))
        try:
            from homeassistant.helpers.aiohttp_client import async_get_clientsession

            session = async_get_clientsession(hass)
            async with session.post(
                endpoint,
                data=body_text,
                headers={"Content-Type": "application/json", "Priority": "max"},
                allow_redirects=False,
                timeout=5,
            ) as resp:
                return 200 <= resp.status < 300
        except Exception as err:
            _LOGGER.warning("UnifiedPush alert send failed: %s", err)
            return False

    alert_manager = AlertCallManager(
        hass=hass,
        state=state,
        notify=_notify,
        save=saver.async_save,
        ledger=ledger,
        push_sender=_send_unified_push,
        is_user_allowed_fn=is_user_allowed,
        resolve_area_fn=_resolve_entity_area_id,
        lock=lock,
    )

    thermostat_cooldowns: dict[str, float] = {}
    ha_temp_unit = str(getattr(getattr(getattr(hass, "config", None), "units", None), "temperature_unit", "°C") or "°C")

    def _to_celsius(raw_val: float, unit_hint: str) -> float:
        return (raw_val - 32.0) * 5.0 / 9.0 if unit_hint.strip() in ("°F", "F", "fahrenheit") else raw_val

    def _power_w(st_obj: dict[str, Any] | None) -> tuple[float | None, int]:
        if not st_obj or st_obj["state"] in ("unavailable", "unknown", "", None):
            return None, 0
        try:
            val = float(st_obj["state"])
            if not math.isfinite(val):
                return None, 0
            unit = str((st_obj.get("attributes") or {}).get("unit_of_measurement") or "W").strip()
            if unit == "kW":
                val *= 1000.0
            elif unit == "MW":
                val *= 1_000_000.0
            elif unit == "mW":
                val /= 1000.0
            return val, int(float(st_obj.get("last_changed") or 0) * 1000)
        except (TypeError, ValueError):
            return None, 0

    async def _tick(_now: Any) -> None:
        pending_calls: list[tuple[str, str, dict[str, Any]]] = []
        changed_keys: list[str] = []
        due_schedules: list[tuple[dict[str, Any], str]] = []
        now_sec = _time.time()
        now_ms = int(now_sec * 1000)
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
                    t_attrs = temp_obj.get("attributes") or {}
                    raw_t = t_attrs.get("current_temperature", temp_obj["state"])
                    t_unit = str(t_attrs.get("unit_of_measurement") or (ha_temp_unit if "current_temperature" in t_attrs else "°C"))
                    try:
                        parsed_temp = float(raw_t)
                        temp_val = _to_celsius(parsed_temp, t_unit) if math.isfinite(parsed_temp) else None
                    except (TypeError, ValueError):
                        temp_val = None
                cd_until = thermostat_cooldowns.get(sw_id)
                if cd_until and now_sec >= cd_until:
                    thermostat_cooldowns.pop(sw_id, None)
                    cd_until = None
                sw_on = (sw_obj["state"] not in ("off", "unavailable", "unknown", "", None)) if domain == "climate" else (sw_obj["state"] == "on")
                max_run = int(vt.get("max_run_sec") or 10_800)
                if sw_on and sw_obj["last_changed"] and (now_sec - sw_obj["last_changed"]) >= max_run:
                    thermostat_cooldowns[sw_id] = now_sec + 1800.0
                    cd_until = thermostat_cooldowns[sw_id]
                action = evaluate_thermostat(
                    vt, sw_obj["state"], sw_obj["last_changed"], temp_val,
                    now_sec=now_sec, max_run_sec=max_run, cooldown_until_sec=cd_until,
                )
                if action:
                    pending_calls.append((domain, action, {"entity_id": sw_id}))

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
            due_timed = state.pop_due_timed_commands(now_ms)
            if due_timed:
                changed_keys.append("timed_commands")
            expired_passes = state.prune_expired_magic_passes(now_ms)
            if expired_passes:
                changed_keys.append("magic_passes")
                for mp in expired_passes:
                    area_set = {str(a).strip().lower() for a in (mp.get("area_ids") or [])}
                    ent_allow = {str(e).strip().lower() for e in (mp.get("entity_ids") or []) if str(e).strip()}
                    for eid, st_obj in all_states.items():
                        dom = eid.split(".", 1)[0]
                        if dom in ("light", "climate") and st_obj.get("state") not in ("off", "unavailable", "unknown"):
                            if ent_allow and eid.lower() not in ent_allow:
                                continue
                            ea = (_resolve_entity_area_id(hass, eid) or "").strip().lower()
                            if ea and ea in area_set:
                                pending_calls.append((dom, "turn_off", {"entity_id": eid}))

            arb = state.data.get("surplus_arbiter") or {}
            arb_cfg = arb.get("config") or {}
            grid_eid = str(arb_cfg.get("grid_power_entity_id") or "").strip()
            bat_eid = str(arb_cfg.get("battery_power_entity_id") or "").strip()
            if arb_cfg.get("enabled") and arb_cfg.get("loads") and grid_eid:
                gw, gts = _power_w(all_states.get(grid_eid))
                bw, bts = _power_w(all_states.get(bat_eid)) if bat_eid else (None, 0)
                load_on = {str(l["entity_id"]): (all_states.get(str(l["entity_id"])) or {}).get("state") == "on" for l in arb_cfg.get("loads") or [] if l.get("entity_id")}
                next_arb_st, arb_actions = evaluate_surplus_arbiter(
                    arb_cfg,
                    {"now_ms": now_ms, "grid_import_w": gw, "grid_measured_at_ms": gts, "has_battery": bool(bat_eid), "battery_charge_w": bw, "battery_measured_at_ms": bts, "load_on": load_on},
                    arb.get("state") or {},
                )
                state.data["surplus_arbiter"] = {"config": arb_cfg, "state": next_arb_st}
                if arb_actions:
                    changed_keys.append("surplus_arbiter")
                    for act in arb_actions:
                        eid = str(act.get("entity_id") or "")
                        if "." in eid:
                            pending_calls.append((eid.split(".", 1)[0], "turn_on" if act.get("turn_on") else "turn_off", {"entity_id": eid}))
            shed = state.data.get("load_shedding") or {}
            shed_cfg = shed.get("config") or {}
            shed_grid_eid = str(shed_cfg.get("grid_power_entity_id") or grid_eid).strip()
            if shed_cfg.get("enabled") and shed_cfg.get("priority_entity_ids") and shed_grid_eid:
                gw, _ = _power_w(all_states.get(shed_grid_eid))
                active_map = {
                    eid: {"on": (all_states.get(eid) or {}).get("state") == "on", "mode": (all_states.get(eid) or {}).get("state", ""), "temp_c": ((all_states.get(eid) or {}).get("attributes") or {}).get("temperature")}
                    for eid in shed_cfg.get("priority_entity_ids") or []
                }
                next_holds, shed_cmds = evaluate_load_shedding(shed_cfg, gw, now_ms, shed.get("holds") or {}, active_map)
                if shed_cmds:
                    journal = list(shed.get("journal") or [])
                    for cmd in shed_cmds:
                        journal.append({"ts_ms": now_ms, "entity_id": cmd["entity_id"], "action": "restore" if cmd["restore"] else "shed", "reason": cmd["reason"]})
                        eid = str(cmd["entity_id"])
                        dom = eid.split(".", 1)[0]
                        if cmd["restore"]:
                            pending_calls.append((dom, "set_hvac_mode" if dom == "climate" and cmd.get("target_mode") else "turn_on", {"entity_id": eid, **({"hvac_mode": cmd["target_mode"]} if dom == "climate" and cmd.get("target_mode") else {})}))
                        else:
                            pending_calls.append((dom, "turn_off", {"entity_id": eid}))
                    state.data["load_shedding"] = {"config": shed_cfg, "holds": next_holds, "journal": journal[-80:]}
                    changed_keys.append("load_shedding")
            if changed_keys:
                await saver.async_save()

        if changed_keys:
            _notify(changed_keys)

        from .energy_arbiter import execute_due_timed_command
        for tc in due_timed:
            try:
                await execute_due_timed_command(hass, tc)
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
        try:
            await pairing_manager.async_sweep_orphan_tokens(now_ms)
        except Exception as err:
            _LOGGER.warning("Pairing orphan token sweep failed: %s", err)

    async def _trigger_schedule(schedule_id: str, phase: str = "on", dry_run: bool = False) -> dict[str, Any]:
        target = next((s for s in (state.data.get("light_schedules") or []) if s.get("id") == schedule_id), None)
        if not target:
            return {"ok": False, "error": "Schedule not found"}
        return await light_coord.execute_schedule(target, phase, dry_run=dry_run)

    unsub = async_track_time_interval(hass, _tick, timedelta(seconds=BRAIN_TICK_INTERVAL_SEC))
    hass.data[DOMAIN] = {
        "state": state,
        "save": saver.async_save,
        "save_immediate": saver.async_save_immediate,
        "saver": saver,
        "notify": _notify,
        "push_hub": push_hub,
        "ledger": ledger,
        "unsub": unsub,
        "lock": lock,
        "light_coord": light_coord,
        "tv_manager": tv_manager,
        "alert_manager": alert_manager,
        "pairing_manager": pairing_manager,
        "magic_pass_sessions": pass_sessions,
        "trigger_schedule": _trigger_schedule,
    }
    async_register_websocket(hass)
    if getattr(hass, "http", None) is not None and not hass.data.get("_house_control_http_registered"):
        hass.http.register_view(SentinelGrafanaWebhookView())
        hass.http.register_view(MagicPassPortalView())
        hass.http.register_view(MagicPassPortalSessionView())
        hass.http.register_view(MagicPassCookieActionView())
        hass.http.register_view(DevicePairingExchangeView())
        hass.http.register_view(AlertCallSnapshotView())
        hass.data["_house_control_http_registered"] = True

    async def _svc_trigger_alert_call(call: Any) -> None:
        data = dict(getattr(call, "data", {}) or {})
        await alert_manager.async_start_call(
            preset=str(data.get("preset") or "doorbell"),
            title=data.get("title"),
            body=data.get("body"),
            camera_entity=str(data.get("camera_entity") or ""),
            single_screen=data.get("single_screen"),
            broadcast=data.get("broadcast"),
            audio_output=data.get("audio_output"),
            active_entity_ids=data.get("active_entity_ids"),
            timeout_sec=int(data.get("timeout_sec") or 30),
        )

    async def _svc_cancel_alert_call(call: Any) -> None:
        data = dict(getattr(call, "data", {}) or {})
        await alert_manager.async_cancel_call(data.get("call_id"), data.get("preset"))

    if hasattr(hass.services, "async_register"):
        hass.services.async_register(DOMAIN, "trigger_alert_call", _svc_trigger_alert_call)
        hass.services.async_register(DOMAIN, "cancel_alert_call", _svc_cancel_alert_call)
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)

    async def _run_repairs_audit(_event: Any = None) -> None:
        await async_sync_repairs(hass, state.data)

    bus_unsubs = [
        hass.bus.async_listen("entity_registry_updated", _run_repairs_audit),
        hass.bus.async_listen("area_registry_updated", _run_repairs_audit),
    ]
    if not getattr(hass, "is_running", False):
        bus_unsubs.append(hass.bus.async_listen_once(EVENT_HOMEASSISTANT_STARTED, _run_repairs_audit))
    hass.data[DOMAIN]["bus_unsubs"] = bus_unsubs
    if getattr(hass, "is_running", False):
        await async_sync_repairs(hass, state.data)
    _LOGGER.info("House Control brain integration initialized (version=%s)", state.data.get("version"))
    return True


async def async_unload_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
    """Unload House Control config entry."""
    unload_ok = await hass.config_entries.async_unload_platforms(entry, PLATFORMS)
    if not unload_ok:
        return False
    runtime = hass.data.pop(DOMAIN, None)
    if runtime and runtime.get("saver"):
        try:
            await runtime["saver"].async_flush()
        except Exception as err:
            _LOGGER.warning("Coalesced store flush failed during unload: %s", err)
    if runtime and runtime.get("alert_manager"):
        runtime["alert_manager"].stop()
    if runtime and runtime.get("tv_manager"):
        runtime["tv_manager"].stop()
    if hasattr(hass.services, "async_remove"):
        hass.services.async_remove(DOMAIN, "trigger_alert_call")
        hass.services.async_remove(DOMAIN, "cancel_alert_call")
    if runtime and runtime.get("light_coord"):
        runtime["light_coord"].stop()
    if runtime and runtime.get("unsub"):
        runtime["unsub"]()
    if runtime and runtime.get("ledger"):
        try:
            runtime["ledger"].close()
        except Exception:
            pass
    for b_unsub in (runtime or {}).get("bus_unsubs", []):
        try:
            b_unsub()
        except Exception:
            pass
    try:
        from homeassistant.helpers import issue_registry as ir

        for iid in (runtime or {}).get("repair_issue_ids", set()):
            ir.async_delete_issue(hass, DOMAIN, iid)
    except Exception:
        pass
    return True
