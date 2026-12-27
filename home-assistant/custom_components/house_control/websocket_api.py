"""WebSocket API for House Control dual-mode sync and always-on brain."""

from __future__ import annotations

from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant, callback

from .const import DOMAIN


def async_register_websocket(hass: HomeAssistant) -> None:
    """Register House Control WebSocket commands."""
    websocket_api.async_register_command(hass, ws_ping)
    websocket_api.async_register_command(hass, ws_get_state)
    websocket_api.async_register_command(hass, ws_update_config)
    websocket_api.async_register_command(hass, ws_ack_baton)
    websocket_api.async_register_command(hass, ws_claim_appliance)
    websocket_api.async_register_command(hass, ws_add_promise)
    websocket_api.async_register_command(hass, ws_delete_promise)


@websocket_api.websocket_command({vol.Required("type"): "house_control/ping"})
@callback
def ws_ping(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data.get(DOMAIN)
    version = runtime["state"].data.get("version", 0) if runtime else 0
    connection.send_result(msg["id"], {"ok": True, "version": version, "capabilities": ["promises", "thermostats", "batons", "claims"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/get_state"})
@callback
def ws_get_state(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    connection.send_result(msg["id"], runtime["state"].data)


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
    runtime = hass.data[DOMAIN]
    data = runtime["state"].update_shared_config(msg["patch"])
    await runtime["save"]()
    connection.send_result(msg["id"], {"version": data["version"], "updated_at_ms": data["updated_at_ms"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/ack_baton",
        vol.Required("baton_id"): str,
        vol.Required("title"): str,
        vol.Required("done"): bool,
        vol.Optional("actor", default="Family"): str,
    }
)
@websocket_api.async_response
async def ws_ack_baton(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    entry = runtime["state"].ack_baton(msg["baton_id"], msg["title"], msg["done"], msg["actor"])
    await runtime["save"]()
    connection.send_result(msg["id"], {"baton": entry, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/claim_appliance",
        vol.Required("entity_id"): str,
        vol.Required("appliance_name"): str,
        vol.Optional("actor", default="Family"): str,
    }
)
@websocket_api.async_response
async def ws_claim_appliance(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data[DOMAIN]
    claim = runtime["state"].claim_appliance(msg["entity_id"], msg["appliance_name"], msg["actor"])
    await runtime["save"]()
    connection.send_result(msg["id"], {"claim": claim, "version": runtime["state"].data["version"]})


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
    runtime = hass.data[DOMAIN]
    promises = runtime["state"].add_promise(msg["promise"])
    await runtime["save"]()
    connection.send_result(msg["id"], {"count": len(promises), "version": runtime["state"].data["version"]})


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
    removed = runtime["state"].remove_promise(msg["promise_id"])
    if removed:
        await runtime["save"]()
    connection.send_result(msg["id"], {"removed": removed, "version": runtime["state"].data["version"]})
