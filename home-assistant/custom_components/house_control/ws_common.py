"""Shared WebSocket/HTTP auth, runtime, CAS, and device-binding helpers."""

from __future__ import annotations

from typing import Any

from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant

try:
    from homeassistant.components.http import HomeAssistantView
except ImportError:  # pragma: no cover - lightweight unit test stubs omit http module
    class HomeAssistantView:  # type: ignore[no-redef]
        requires_auth = False
        url = ""
        name = ""

from .const import DOMAIN


def _is_admin(connection: websocket_api.ActiveConnection) -> bool:
    user = getattr(connection, "user", None)
    return bool(getattr(user, "is_admin", False)) if user else False


def _user_id(connection: websocket_api.ActiveConnection) -> str:
    user = getattr(connection, "user", None)
    return str(getattr(user, "id", "") or "").strip()


def _resolve_entity_area_id(hass: HomeAssistant, entity_id: str) -> str | None:
    try:
        from homeassistant.helpers import device_registry as dr, entity_registry as er

        ent_reg = er.async_get(hass)
        entry = ent_reg.async_get(entity_id)
        if entry is None:
            return None
        if getattr(entry, "area_id", None):
            return str(entry.area_id)
        if getattr(entry, "device_id", None):
            dev = dr.async_get(hass).async_get(entry.device_id)
            if dev is not None and getattr(dev, "area_id", None):
                return str(dev.area_id)
    except Exception:
        return None
    return None


def _actor_name(connection: websocket_api.ActiveConnection) -> str:
    user = getattr(connection, "user", None)
    name = getattr(user, "name", None) if user else None
    cleaned = str(name).strip()[:64] if name else ""
    return cleaned or "Family"


def _display_name_for_conn(connection: websocket_api.ActiveConnection, fallback: str) -> str:
    user = getattr(connection, "user", None)
    name = getattr(user, "name", None) if user is not None else None
    return str(name or fallback or "Member")[:64]


def _refresh_token_id_for_conn(connection: websocket_api.ActiveConnection) -> str | None:
    tok = getattr(connection, "refresh_token_id", None)
    if tok:
        return str(tok)
    user_tok = getattr(getattr(connection, "user", None), "refresh_token_id", None)
    return str(user_tok) if user_tok else None


def _get_runtime(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg_id: int,
) -> dict[str, Any] | None:
    runtime = hass.data.get(DOMAIN)
    if not runtime:
        connection.send_error(msg_id, "not_loaded", "House Control runtime not initialized")
        return None
    return runtime


def _check_expected_version(
    runtime: dict[str, Any],
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> bool:
    expected = msg.get("expected_version")
    if expected is None:
        return True
    actual = int(runtime["state"].data.get("version", 0))
    if isinstance(expected, bool) or not isinstance(expected, int) or expected != actual:
        connection.send_error(
            msg["id"],
            "version_conflict",
            f"Expected state version {expected}, current version is {actual}",
        )
        return False
    return True


def _resolve_bound_device_id(
    runtime: dict[str, Any],
    connection: websocket_api.ActiveConnection,
    requested_did: str | None,
) -> tuple[str | None, str]:
    """Bind alert/timing calls to the caller's own device_id (admins may act for any device)."""
    uid = _user_id(connection)
    is_adm = _is_admin(connection)
    raw = str(requested_did or "").strip()[:80]
    paired = runtime["state"].data.get("paired_devices") or {}
    if not raw:
        return (uid or "device"), ""
    if is_adm:
        return raw, ""
    existing = paired.get(raw)
    if isinstance(existing, dict):
        owner = str(existing.get("user_id") or "")
        if owner and owner != uid:
            return None, "Device belongs to another user"
    return raw, ""
