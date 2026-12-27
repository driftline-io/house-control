"""WebSocket API for House Control dual-mode sync and always-on brain."""

from __future__ import annotations

from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant, callback

from .brain import is_valid_entity_id, normalize_thermostat, validate_promise
from .const import DOMAIN
from .store import (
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
        {"ok": True, "version": version, "capabilities": ["promises", "thermostats", "batons", "claims", "subscribe"]},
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
