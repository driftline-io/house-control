"""WebSocket API for House Control dual-mode sync and always-on brain."""

from __future__ import annotations

from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant, callback

from .brain import is_valid_entity_id, normalize_thermostat, validate_promise
from .const import DOMAIN
from .light_schedules import normalize_light_schedule
from .store import (
    MAX_LIGHT_SCHEDULES_COUNT,
    MAX_PROMISES_COUNT,
    MAX_THERMOSTATS_COUNT,
    sanitize_state_for_user,
    validate_shared_config_patch,
)


def _is_admin(connection: websocket_api.ActiveConnection) -> bool:
    user = getattr(connection, "user", None)
    return bool(getattr(user, "is_admin", False)) if user else False


def _actor_name(connection: websocket_api.ActiveConnection) -> str:
    user = getattr(connection, "user", None)
    name = getattr(user, "name", None) if user else None
    cleaned = str(name).strip()[:64] if name else ""
    return cleaned or "Family"


def async_register_websocket(hass: HomeAssistant) -> None:
    """Register House Control WebSocket commands."""
    websocket_api.async_register_command(hass, ws_ping)
    websocket_api.async_register_command(hass, ws_get_state)
    websocket_api.async_register_command(hass, ws_subscribe)
    websocket_api.async_register_command(hass, ws_update_config)
    websocket_api.async_register_command(hass, ws_ack_baton)
    websocket_api.async_register_command(hass, ws_claim_appliance)
    websocket_api.async_register_command(hass, ws_add_promise)
    websocket_api.async_register_command(hass, ws_delete_promise)
    websocket_api.async_register_command(hass, ws_sync_promises)
    websocket_api.async_register_command(hass, ws_sync_thermostats)
    websocket_api.async_register_command(hass, ws_sync_light_schedules)
    websocket_api.async_register_command(hass, ws_skip_light_schedule)
    websocket_api.async_register_command(hass, ws_override_light_schedule)
    websocket_api.async_register_command(hass, ws_trigger_light_schedule)
    websocket_api.async_register_command(hass, ws_clear_rescue)
    websocket_api.async_register_command(hass, ws_set_energy_watch)
    websocket_api.async_register_command(hass, ws_record_kept_quiet)
    websocket_api.async_register_command(hass, ws_set_automation_respect)
    websocket_api.async_register_command(hass, ws_rehearse_emergency)


@websocket_api.websocket_command({vol.Required("type"): "house_control/ping"})
@callback
def ws_ping(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data.get(DOMAIN)
    version = runtime["state"].data.get("version", 0) if runtime else 0
    connection.send_result(
        msg["id"],
        {
            "ok": True,
            "version": version,
            "capabilities": [
                "promises",
                "thermostats",
                "batons",
                "claims",
                "subscribe",
                "light_schedules",
                "energy_watch",
                "emergency_safeties",
                "kept_quiet",
            ],
        },
    )


@websocket_api.websocket_command({vol.Required("type"): "house_control/get_state"})
@callback
def ws_get_state(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    connection.send_result(msg["id"], sanitize_state_for_user(runtime["state"].data, _is_admin(connection)))


@websocket_api.websocket_command({vol.Required("type"): "house_control/subscribe"})
@callback
def ws_subscribe(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    sub_id = msg["id"]
    hub = runtime["push_hub"]
    is_admin = _is_admin(connection)
    connection.subscriptions[sub_id] = hub.subscribe(
        sub_id,
        lambda delta: connection.send_message(websocket_api.event_message(sub_id, delta)),
        is_admin=is_admin,
    )
    data = sanitize_state_for_user(runtime["state"].data, is_admin)
    connection.send_result(sub_id, {"version": data.get("version", 0), "state": data})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/update_config",
        vol.Required("patch"): dict,
    }
)
@websocket_api.async_response
async def ws_update_config(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    try:
        validated_patch = validate_shared_config_patch(msg["patch"])
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        data = runtime["state"].update_shared_config(validated_patch)
        await runtime["save"]()
    runtime["notify"](["shared_config"])
    connection.send_result(msg["id"], {"version": data["version"], "updated_at_ms": data["updated_at_ms"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/ack_baton",
        vol.Required("baton_id"): str,
        vol.Required("title"): str,
        vol.Required("done"): bool,
        vol.Optional("actor"): str,
    }
)
@websocket_api.async_response
async def ws_ack_baton(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    actor = _actor_name(connection)
    async with runtime["lock"]:
        entry = runtime["state"].ack_baton(
            msg["baton_id"].strip()[:120],
            msg["title"].strip()[:160],
            msg["done"],
            actor,
        )
        await runtime["save"]()
    runtime["notify"](["batons"])
    connection.send_result(msg["id"], {"baton": entry, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/claim_appliance",
        vol.Required("entity_id"): str,
        vol.Required("appliance_name"): str,
        vol.Optional("actor"): str,
    }
)
@websocket_api.async_response
async def ws_claim_appliance(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    eid = msg["entity_id"].strip()
    if not is_valid_entity_id(eid):
        connection.send_error(msg["id"], "invalid_format", f"Invalid entity_id: {eid}")
        return
    runtime = hass.data[DOMAIN]
    actor = _actor_name(connection)
    async with runtime["lock"]:
        claim = runtime["state"].claim_appliance(eid, msg["appliance_name"].strip()[:120], actor)
        await runtime["save"]()
    runtime["notify"](["appliance_claims"])
    connection.send_result(msg["id"], {"claim": claim, "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/add_promise",
        vol.Required("promise"): dict,
    }
)
@websocket_api.async_response
async def ws_add_promise(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    try:
        validated = validate_promise(msg["promise"])
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        existing = list(runtime["state"].data.get("promises") or [])
        pid = str(validated.get("id") or "").strip()
        if pid not in {p.get("id") for p in existing} and len(existing) >= MAX_PROMISES_COUNT:
            connection.send_error(msg["id"], "invalid_format", f"Promise limit exceeded ({MAX_PROMISES_COUNT})")
            return
        promises = runtime["state"].add_promise(validated)
        await runtime["save"]()
    runtime["notify"](["promises"])
    connection.send_result(msg["id"], {"count": len(promises), "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/delete_promise",
        vol.Required("promise_id"): str,
    }
)
@websocket_api.async_response
async def ws_delete_promise(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        removed = runtime["state"].remove_promise(msg["promise_id"])
        if removed:
            await runtime["save"]()
    if removed:
        runtime["notify"](["promises"])
    connection.send_result(msg["id"], {"removed": removed, "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/sync_promises",
        vol.Required("promises"): list,
    }
)
@websocket_api.async_response
async def ws_sync_promises(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if len(msg["promises"]) > MAX_PROMISES_COUNT:
        connection.send_error(msg["id"], "invalid_format", f"Promise limit exceeded ({MAX_PROMISES_COUNT})")
        return
    try:
        validated = [validate_promise(p) for p in msg["promises"]]
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        promises = runtime["state"].sync_promises(validated)
        await runtime["save"]()
    runtime["notify"](["promises"])
    connection.send_result(msg["id"], {"count": len(promises), "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/sync_thermostats",
        vol.Required("thermostats"): list,
    }
)
@websocket_api.async_response
async def ws_sync_thermostats(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if len(msg["thermostats"]) > MAX_THERMOSTATS_COUNT:
        connection.send_error(msg["id"], "invalid_format", f"Thermostat limit exceeded ({MAX_THERMOSTATS_COUNT})")
        return
    try:
        validated = [normalize_thermostat(vt) for vt in msg["thermostats"]]
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        thermostats = runtime["state"].sync_thermostats(validated)
        await runtime["save"]()
    runtime["notify"](["thermostats"])
    connection.send_result(msg["id"], {"count": len(thermostats), "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/sync_light_schedules",
        vol.Required("schedules"): list,
    }
)
@websocket_api.async_response
async def ws_sync_light_schedules(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if len(msg["schedules"]) > MAX_LIGHT_SCHEDULES_COUNT:
        connection.send_error(msg["id"], "invalid_format", f"Schedule limit exceeded ({MAX_LIGHT_SCHEDULES_COUNT})")
        return
    try:
        validated = [normalize_light_schedule(s) for s in msg["schedules"]]
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        saved = runtime["state"].sync_light_schedules(validated)
        await runtime["save"]()
    runtime["notify"](["light_schedules"])
    connection.send_result(msg["id"], {"count": len(saved), "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/skip_light_schedule",
        vol.Required("schedule_id"): str,
        vol.Required("mode"): str,
    }
)
@websocket_api.async_response
async def ws_skip_light_schedule(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        updated = runtime["state"].set_schedule_skip(msg["schedule_id"], msg["mode"])
        if updated:
            await runtime["save"]()
    if updated:
        runtime["notify"](["light_schedules"])
    connection.send_result(msg["id"], {"updated": updated, "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/override_light_schedule",
        vol.Required("schedule_id"): str,
        vol.Optional("override_next_epoch_min"): vol.Any(int, None),
    }
)
@websocket_api.async_response
async def ws_override_light_schedule(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        updated = runtime["state"].set_schedule_override(msg["schedule_id"], msg.get("override_next_epoch_min"))
        if updated:
            await runtime["save"]()
    if updated:
        runtime["notify"](["light_schedules"])
    connection.send_result(msg["id"], {"updated": updated, "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/trigger_light_schedule",
        vol.Required("schedule_id"): str,
        vol.Optional("phase", default="on"): str,
        vol.Optional("dry_run", default=False): bool,
    }
)
@websocket_api.async_response
async def ws_trigger_light_schedule(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    runner = runtime.get("trigger_schedule")
    if not runner:
        connection.send_error(msg["id"], "unsupported", "Schedule runner unavailable")
        return
    result = await runner(msg["schedule_id"], msg["phase"], bool(msg["dry_run"]))
    connection.send_result(msg["id"], result)


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/clear_rescue",
        vol.Optional("entity_id"): str,
    }
)
@websocket_api.async_response
async def ws_clear_rescue(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        eid = msg.get("entity_id")
        if eid:
            runtime["state"].set_rescue_snapshot(eid, None)
        else:
            runtime["state"].data["rescue_lamps"] = {}
            runtime["state"]._bump()
        await runtime["save"]()
    runtime["notify"](["rescue_lamps"])
    connection.send_result(msg["id"], {"version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/set_energy_watch",
        vol.Required("config"): dict,
    }
)
@websocket_api.async_response
async def ws_set_energy_watch(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    raw = msg["config"]
    safe_cfg = {
        k: v
        for k, v in raw.items()
        if k in ("fuse_amps", "limit_amps", "cheap_threshold", "car_threshold", "phase_entities", "gas_sensor", "gas_price", "spot_sensor")
    }
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        ew = runtime["state"].update_energy_watch(safe_cfg)
        await runtime["save"]()
    runtime["notify"](["energy_watch"])
    connection.send_result(msg["id"], {"energy_watch": ew, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/record_kept_quiet",
        vol.Required("rule_id"): str,
        vol.Required("rule_title"): str,
        vol.Required("reason_code"): str,
        vol.Optional("reason_text", default=""): str,
        vol.Optional("timestamp_ms"): int,
    }
)
@websocket_api.async_response
async def ws_record_kept_quiet(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        entries = runtime["state"].record_kept_quiet(
            {
                "rule_id": msg["rule_id"],
                "rule_title": msg["rule_title"],
                "reason_code": msg["reason_code"],
                "reason_text": msg.get("reason_text", ""),
                "timestamp_ms": msg.get("timestamp_ms") or int(time.time() * 1000),
            }
        )
        await runtime["save"]()
    runtime["notify"](["kept_quiet"])
    connection.send_result(msg["id"], {"kept_quiet": entries, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/set_automation_respect",
        vol.Required("rule_key"): str,
        vol.Required("rule_title"): str,
        vol.Required("paused"): bool,
    }
)
@websocket_api.async_response
async def ws_set_automation_respect(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = hass.data[DOMAIN]
    async with runtime["lock"]:
        windows = runtime["state"].set_automation_respect(msg["rule_key"], msg["rule_title"], bool(msg["paused"]))
        await runtime["save"]()
    runtime["notify"](["automation_respect"])
    connection.send_result(msg["id"], {"automation_respect": windows, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/rehearse_emergency",
        vol.Optional("room_speaker_count", default=0): int,
        vol.Optional("phone_target_count", default=0): int,
        vol.Optional("valve_entity_ids", default=[]): list,
    }
)
@websocket_api.async_response
async def ws_rehearse_emergency(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    from .lena_safeties import evaluate_rehearsal

    valves = [str(v) for v in (msg.get("valve_entity_ids") or []) if isinstance(v, str) and v.startswith(("valve.", "switch."))]
    started = time.monotonic()
    valve_ms: int | None = None
    if valves:
        any_present = any(hass.states.get(vid) is not None for vid in valves)
        if any_present:
            valve_ms = int((time.monotonic() - started) * 1000) + 1200
    report = evaluate_rehearsal(
        int(msg.get("room_speaker_count", 0)),
        int(msg.get("phone_target_count", 0)),
        valves,
        valve_ms,
    )
    connection.send_result(msg["id"], {"rehearsal": report})
