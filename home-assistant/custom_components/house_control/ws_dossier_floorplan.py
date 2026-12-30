"""WebSocket handlers for hub-synced Home Dossier & 2D Floorplan metadata."""

from __future__ import annotations

import json
import re
from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant

from .ws_common import _get_runtime, _is_admin

MAX_DOSSIER_BYTES = 32 * 1024
MAX_FLOORPLAN_META_BYTES = 64 * 1024

_SENSITIVE_KEY_RX = re.compile(r"(?i)(password|passcode|pin|secret|token|alarm_code|credential)")
_SENSITIVE_VAL_RX = re.compile(r"(?i)(password\s*[:=]|pin\s*code|secret\s*[:=]|token\s*[:=]|hc1\.|hcsec_|bearer\s+[A-Za-z0-9._-]+)")


def sanitize_dossier_dict(raw: Any) -> dict[str, str]:
    """Defensively strips any sensitive keys or values from a dossier mapping."""
    if not isinstance(raw, dict):
        return {}
    out: dict[str, str] = {}
    for k, v in raw.items():
        ks = str(k).strip()[:64]
        if not ks or _SENSITIVE_KEY_RX.search(ks):
            continue
        vs = str(v)[:2048] if v is not None else ""
        if _SENSITIVE_VAL_RX.search(vs):
            continue
        out[ks] = vs
    return out


def validate_dossier_payload(raw: Any) -> tuple[dict[str, str] | None, str | None]:
    """Validates admin dossier payload size and forbids PINs/passwords/secrets/tokens."""
    if not isinstance(raw, dict):
        return None, "invalid_dossier"
    encoded = json.dumps(raw, separators=(",", ":"))
    if len(encoded.encode("utf-8")) > MAX_DOSSIER_BYTES:
        return None, "dossier_too_large"
    clean: dict[str, str] = {}
    for k, v in raw.items():
        ks = str(k).strip()[:64]
        if not ks:
            continue
        if _SENSITIVE_KEY_RX.search(ks):
            return None, "sensitive_field_forbidden"
        if not isinstance(v, (str, int, float, bool)) and v is not None:
            return None, "invalid_dossier_value"
        vs = "" if v is None else str(v)[:2048]
        if _SENSITIVE_VAL_RX.search(vs):
            return None, "sensitive_value_forbidden"
        clean[ks] = vs
    return clean, None


def validate_floorplan_meta(raw: Any) -> tuple[dict[str, Any] | None, str | None]:
    """Validates floorplan metadata size and normalized pin coordinates in [0.0, 1.0]."""
    if not isinstance(raw, dict):
        return None, "invalid_floorplan_meta"
    encoded = json.dumps(raw, separators=(",", ":"))
    if len(encoded.encode("utf-8")) > MAX_FLOORPLAN_META_BYTES:
        return None, "floorplan_meta_too_large"
    floors = raw.get("floors")
    if floors is not None:
        if not isinstance(floors, dict):
            return None, "invalid_floors"
        for fmeta in floors.values():
            if not isinstance(fmeta, dict):
                return None, "invalid_floor_entry"
            pins = fmeta.get("pins")
            if pins is None:
                continue
            if not isinstance(pins, dict):
                return None, "invalid_pins"
            for coord in pins.values():
                if not isinstance(coord, dict):
                    return None, "invalid_pin_coord"
                for axis in ("x", "y"):
                    val = coord.get(axis)
                    if not isinstance(val, (int, float)) or isinstance(val, bool) or not (0.0 <= float(val) <= 1.0):
                        return None, "pin_coord_out_of_range"
    return dict(raw), None


@websocket_api.websocket_command({vol.Required("type"): "house_control/get_home_dossier"})
@websocket_api.async_response
async def ws_get_home_dossier(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    dossier = sanitize_dossier_dict(runtime["state"].data.get("home_dossier"))
    connection.send_result(msg["id"], {"dossier": dossier})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/save_home_dossier",
        vol.Required("dossier"): dict,
    }
)
@websocket_api.async_response
async def ws_save_home_dossier(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin permission required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    clean, err = validate_dossier_payload(msg["dossier"])
    if err is not None or clean is None:
        connection.send_error(msg["id"], err or "invalid_dossier", f"Rejected dossier: {err}")
        return
    state = runtime["state"]
    async with state.tx(["home_dossier"]) as data:
        data["home_dossier"] = clean
    connection.send_result(msg["id"], {"ok": True, "dossier": clean})


@websocket_api.websocket_command({vol.Required("type"): "house_control/get_floorplan_meta"})
@websocket_api.async_response
async def ws_get_floorplan_meta(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    meta = runtime["state"].data.get("floorplan_meta")
    connection.send_result(msg["id"], {"meta": dict(meta) if isinstance(meta, dict) else {}})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/save_floorplan_meta",
        vol.Required("meta"): dict,
    }
)
@websocket_api.async_response
async def ws_save_floorplan_meta(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin permission required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    clean, err = validate_floorplan_meta(msg["meta"])
    if err is not None or clean is None:
        connection.send_error(msg["id"], err or "invalid_floorplan_meta", f"Rejected floorplan metadata: {err}")
        return
    state = runtime["state"]
    async with state.tx(["floorplan_meta"]) as data:
        data["floorplan_meta"] = clean
    connection.send_result(msg["id"], {"ok": True, "meta": clean})
