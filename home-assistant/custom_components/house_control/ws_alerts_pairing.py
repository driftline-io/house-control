"""Alert calls, latency diagnostics, QR device pairing & token renewal WS/HTTP handlers."""

from __future__ import annotations

import json
from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant, callback

from .alert_calls import now_ms
from .const import DOMAIN
from .store import is_user_allowed
from .ws_common import (
    HomeAssistantView,
    _display_name_for_conn,
    _get_runtime,
    _is_admin,
    _refresh_token_id_for_conn,
    _resolve_bound_device_id,
    _resolve_entity_area_id,
    _user_id,
)

_MAX_PAIR_BODY_BYTES = 16_384


def _save_fn(runtime: dict[str, Any], *, immediate: bool = False):
    return (runtime.get("save_immediate") or runtime["save"]) if immediate else runtime["save"]


def _redact_alert_call_for_user(
    hass: HomeAssistant,
    state_data: dict[str, Any],
    call: dict[str, Any],
    user_id: str,
    is_admin: bool,
) -> dict[str, Any]:
    if is_admin:
        return call
    out = {k: v for k, v in call.items() if k not in ("device_ids", "declined_by")}
    cam_eid = str(out.get("camera_entity") or "")
    if out.get("snapshot_url") and cam_eid:
        ok, _ = is_user_allowed(
            state_data,
            user_id,
            False,
            area_id=_resolve_entity_area_id(hass, cam_eid),
            entity_id=cam_eid,
            sub_view="security",
        )
        if not ok:
            out["snapshot_url"] = ""
            out["camera_entity"] = ""
    return out


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/alert_start",
        vol.Optional("preset", default="doorbell"): str,
        vol.Optional("title"): str,
        vol.Optional("body"): str,
        vol.Optional("camera_entity", default=""): str,
        vol.Optional("single_screen"): bool,
        vol.Optional("broadcast"): bool,
        vol.Optional("audio_output"): str,
        vol.Optional("target_device_ids"): list,
        vol.Optional("escalation_device_ids"): list,
        vol.Optional("timeout_sec", default=30): int,
        vol.Optional("escalation_timeout_sec", default=25): int,
        vol.Optional("active_entity_ids"): list,
        vol.Optional("actions"): list,
        vol.Optional("is_test", default=False): bool,
    }
)
@websocket_api.async_response
async def ws_alert_start(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    call = await mgr.async_start_call(
        preset=msg.get("preset", "doorbell"),
        title=msg.get("title"),
        body=msg.get("body"),
        camera_entity=msg.get("camera_entity", ""),
        single_screen=msg.get("single_screen"),
        broadcast=msg.get("broadcast"),
        audio_output=msg.get("audio_output"),
        target_device_ids=msg.get("target_device_ids"),
        escalation_device_ids=msg.get("escalation_device_ids"),
        timeout_sec=int(msg.get("timeout_sec", 30)),
        escalation_timeout_sec=int(msg.get("escalation_timeout_sec", 25)),
        active_entity_ids=msg.get("active_entity_ids"),
        actions=msg.get("actions"),
        is_test=bool(msg.get("is_test", False)),
    )
    connection.send_result(msg["id"], {"call": call})


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/alert_answer", vol.Required("call_id"): str, vol.Optional("device_id", default=""): str}
)
@websocket_api.async_response
async def ws_alert_answer(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    did, err = _resolve_bound_device_id(runtime, connection, msg.get("device_id"))
    if did is None:
        connection.send_error(msg["id"], "unauthorized", err)
        return
    try:
        call = await mgr.async_answer(str(msg["call_id"]), did, _display_name_for_conn(connection, did))
    except ValueError as call_err:
        connection.send_error(msg["id"], "call_error", str(call_err))
        return
    connection.send_result(msg["id"], {"call": _redact_alert_call_for_user(hass, runtime["state"].data, call, _user_id(connection), _is_admin(connection))})


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/alert_decline", vol.Required("call_id"): str, vol.Optional("device_id", default=""): str}
)
@websocket_api.async_response
async def ws_alert_decline(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    did, err = _resolve_bound_device_id(runtime, connection, msg.get("device_id"))
    if did is None:
        connection.send_error(msg["id"], "unauthorized", err)
        return
    try:
        call = await mgr.async_decline(str(msg["call_id"]), did, _display_name_for_conn(connection, did))
    except ValueError as call_err:
        connection.send_error(msg["id"], "call_error", str(call_err))
        return
    connection.send_result(msg["id"], {"call": _redact_alert_call_for_user(hass, runtime["state"].data, call, _user_id(connection), _is_admin(connection))})


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/alert_hangup", vol.Required("call_id"): str, vol.Optional("device_id", default=""): str}
)
@websocket_api.async_response
async def ws_alert_hangup(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    did, err = _resolve_bound_device_id(runtime, connection, msg.get("device_id"))
    if did is None:
        connection.send_error(msg["id"], "unauthorized", err)
        return
    try:
        call = await mgr.async_hangup(str(msg["call_id"]), did)
    except ValueError as call_err:
        connection.send_error(msg["id"], "call_error", str(call_err))
        return
    connection.send_result(msg["id"], {"call": _redact_alert_call_for_user(hass, runtime["state"].data, call, _user_id(connection), _is_admin(connection))})


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/alert_cancel", vol.Optional("call_id"): str, vol.Optional("preset"): str}
)
@websocket_api.async_response
async def ws_alert_cancel(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    count = await mgr.async_cancel_call(msg.get("call_id"), msg.get("preset"))
    connection.send_result(msg["id"], {"cancelled": count})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/alert_run_action",
        vol.Required("call_id"): str,
        vol.Required("action_id"): str,
        vol.Optional("device_id", default=""): str,
        vol.Optional("code"): str,
    }
)
@websocket_api.async_response
async def ws_alert_run_action(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    did, err = _resolve_bound_device_id(runtime, connection, msg.get("device_id"))
    if did is None:
        connection.send_error(msg["id"], "unauthorized", err)
        return
    try:
        call = await mgr.async_run_action(
            str(msg["call_id"]),
            did,
            str(msg["action_id"]),
            _user_id(connection),
            _is_admin(connection),
            code=msg.get("code"),
            answerer_name=_display_name_for_conn(connection, did),
        )
    except PermissionError as perm_err:
        connection.send_error(msg["id"], "unauthorized", str(perm_err))
        return
    except ValueError as call_err:
        connection.send_error(msg["id"], "call_error", str(call_err))
        return
    connection.send_result(msg["id"], {"call": _redact_alert_call_for_user(hass, runtime["state"].data, call, _user_id(connection), _is_admin(connection))})


@websocket_api.websocket_command({vol.Required("type"): "house_control/alert_list", vol.Optional("limit", default=20): int})
@callback
def ws_alert_list(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    is_adm = _is_admin(connection)
    uid = _user_id(connection)
    raw_calls = mgr.list_calls(int(msg.get("limit", 20))) if mgr else []
    calls = [_redact_alert_call_for_user(hass, runtime["state"].data, c, uid, is_adm) for c in raw_calls]
    diag = runtime["state"].data.get("alert_diagnostics") or {"trace_latency": False, "recent_traces": []}
    result: dict[str, Any] = {"calls": calls, "trace_latency": bool(diag.get("trace_latency", False))}
    if is_adm:
        result["recent_traces"] = list(diag.get("recent_traces") or [])
    connection.send_result(msg["id"], result)


@websocket_api.websocket_command({vol.Required("type"): "house_control/alert_set_diagnostics", vol.Required("trace_latency"): bool})
@websocket_api.async_response
async def ws_alert_set_diagnostics(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    async with runtime["lock"]:
        diag = mgr.set_trace_enabled(bool(msg["trace_latency"]))
        await _save_fn(runtime)( )
    connection.send_result(msg["id"], diag)


@websocket_api.websocket_command({vol.Required("type"): "house_control/time"})
@callback
def ws_time(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    connection.send_result(msg["id"], {"now": now_ms()})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/alert_report_timing",
        vol.Required("call_id"): str,
        vol.Required("report"): dict,
        vol.Optional("device_id", default=""): str,
    }
)
@websocket_api.async_response
async def ws_alert_report_timing(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    did, err = _resolve_bound_device_id(runtime, connection, msg.get("device_id"))
    if did is None:
        connection.send_error(msg["id"], "unauthorized", err)
        return
    async with runtime["lock"]:
        summary = mgr.record_latency_report(str(msg["call_id"]), did, dict(msg.get("report") or {}))
        if summary is not None:
            await _save_fn(runtime)()
    connection.send_result(msg["id"], {"summary": summary})


@websocket_api.websocket_command({vol.Required("type"): "house_control/pairing_create", vol.Required("user_id"): str, vol.Required("base_url"): str})
@callback
def ws_pairing_create(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    pm = runtime.get("pairing_manager")
    if pm is None:
        connection.send_error(msg["id"], "unavailable", "Pairing manager unavailable")
        return
    try:
        res = pm.create_code(str(msg["user_id"]), str(msg["base_url"]))
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    connection.send_result(msg["id"], res)


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/pairing_register_device",
        vol.Required("device_id"): str,
        vol.Required("name"): str,
        vol.Optional("platform", default="android"): str,
        vol.Optional("push_endpoint", default=""): str,
        vol.Optional("push_secret", default=""): str,
        vol.Optional("push_e2e_key", default=""): str,
    }
)
@websocket_api.async_response
async def ws_pairing_register_device(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    pm = runtime.get("pairing_manager")
    if pm is None:
        connection.send_error(msg["id"], "unavailable", "Pairing manager unavailable")
        return
    try:
        dev = await pm.async_register_device(
            device_id=str(msg["device_id"]),
            refresh_token_id=_refresh_token_id_for_conn(connection),
            name=str(msg["name"]),
            platform=str(msg.get("platform") or "android"),
            user_id=_user_id(connection),
            push_endpoint=str(msg.get("push_endpoint") or ""),
            push_secret=str(msg.get("push_secret") or ""),
            push_e2e_key=str(msg.get("push_e2e_key") or ""),
            is_admin=_is_admin(connection),
        )
    except PermissionError as err:
        connection.send_error(msg["id"], "unauthorized", str(err))
        return
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    connection.send_result(msg["id"], {"device": dev})


@websocket_api.websocket_command({vol.Required("type"): "house_control/pairing_renew_token", vol.Required("device_id"): str})
@websocket_api.async_response
async def ws_pairing_renew_token(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    pm = runtime.get("pairing_manager")
    if pm is None:
        connection.send_error(msg["id"], "unavailable", "Pairing manager unavailable")
        return
    try:
        res = await pm.async_renew_token(
            device_id=str(msg["device_id"]),
            user_id=_user_id(connection),
            current_refresh_token_id=_refresh_token_id_for_conn(connection),
            is_admin=_is_admin(connection),
        )
    except PermissionError as err:
        connection.send_error(msg["id"], "unauthorized", str(err))
        return
    except ValueError as err:
        connection.send_error(msg["id"], "not_found", str(err))
        return
    connection.send_result(msg["id"], res)


@websocket_api.websocket_command({vol.Required("type"): "house_control/pairing_list_devices"})
@callback
def ws_pairing_list_devices(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    pm = runtime.get("pairing_manager")
    connection.send_result(msg["id"], {"devices": pm.list_devices() if pm else []})


@websocket_api.websocket_command({vol.Required("type"): "house_control/pairing_revoke_device", vol.Required("device_id"): str})
@websocket_api.async_response
async def ws_pairing_revoke_device(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    pm = runtime.get("pairing_manager")
    if pm is None:
        connection.send_error(msg["id"], "unavailable", "Pairing manager unavailable")
        return
    removed = await pm.async_revoke_device(str(msg["device_id"]))
    connection.send_result(msg["id"], {"revoked": removed})


class DevicePairingExchangeView(HomeAssistantView):
    """Unauthenticated single-use code exchange for 10-minute admin QR pairing."""

    requires_auth = False
    url = "/api/house_control/pair"
    name = "api:house_control:device_pair"

    async def post(self, request: Any) -> Any:
        from aiohttp import web

        hass = request.app["hass"]
        runtime = hass.data.get(DOMAIN)
        pm = runtime.get("pairing_manager") if runtime else None
        if pm is None:
            return web.json_response({"error": "Pairing unavailable"}, status=503)
        raw_body = await request.read()
        if len(raw_body) > _MAX_PAIR_BODY_BYTES:
            return web.json_response({"error": "Payload too large"}, status=413)
        try:
            body = json.loads(raw_body.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            return web.json_response({"error": "Invalid JSON"}, status=400)
        if not isinstance(body, dict):
            return web.json_response({"error": "Invalid JSON"}, status=400)
        code = str(body.get("code") or "")
        name = str(body.get("name") or "House Control Device")
        remote_ip = str(getattr(request, "remote", "") or "")
        status, payload = await pm.async_exchange(code, name, remote_ip=remote_ip)
        if status == "rate_limited":
            return web.json_response({"error": "Too many pairing attempts"}, status=429)
        if status != "ok" or payload is None:
            return web.json_response({"error": "Invalid or expired pairing code"}, status=401)
        return web.json_response(payload, status=200)


class AlertCallSnapshotView(HomeAssistantView):
    """RBAC-enforced authenticated snapshot endpoint for active alert calls."""

    requires_auth = True
    url = "/api/house_control/alert_image/{call_id}"
    name = "api:house_control:alert_image"

    async def get(self, request: Any, call_id: str) -> Any:
        from aiohttp import web

        user = request.get("hass_user")
        if user is None:
            return web.Response(status=401)
        hass = request.app["hass"]
        runtime = hass.data.get(DOMAIN)
        mgr = runtime.get("alert_manager") if runtime else None
        if mgr is None:
            return web.Response(status=503)
        cid = str(call_id).strip()
        is_adm = bool(getattr(user, "is_admin", False))
        if not is_adm:
            cam_eid = mgr.get_call_camera(cid) if hasattr(mgr, "get_call_camera") else ""
            if not cam_eid:
                return web.Response(status=403)
            ok, _reason = is_user_allowed(
                runtime["state"].data,
                str(getattr(user, "id", "") or ""),
                False,
                area_id=_resolve_entity_area_id(hass, cam_eid),
                entity_id=cam_eid,
                sub_view="security",
            )
            if not ok:
                return web.Response(status=403)
        item = mgr.get_image(cid)
        if item is None:
            return web.Response(status=404)
        content_type, data = item
        return web.Response(body=data, content_type=content_type or "image/jpeg", headers={"Cache-Control": "no-store"})
