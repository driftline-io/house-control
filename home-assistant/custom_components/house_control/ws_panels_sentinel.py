"""Wall-panel state, lux calibration, Sentinel webhook, backup & repair WS handlers."""

from __future__ import annotations

import json
import math
import secrets
from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant, callback

from .brain import is_valid_entity_id
from .const import DOMAIN
from .state_tx import state_transaction
from .ws_common import HomeAssistantView, _get_runtime, _is_admin


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/report_panel_state",
        vol.Required("slug"): str,
        vol.Optional("name"): str,
        vol.Optional("mode"): str,
        vol.Optional("dark"): bool,
        vol.Optional("lux"): vol.Any(float, int, None),
        vol.Optional("motion"): bool,
        vol.Optional("face"): bool,
        vol.Optional("screen"): bool,
        vol.Optional("battery_pct"): vol.Any(int, float, None),
        vol.Optional("battery_temp_c"): vol.Any(float, int, None),
        vol.Optional("photos_at_night"): bool,
        vol.Optional("knock_at_night"): bool,
        vol.Optional("reload_after_restart"): bool,
    }
)
@websocket_api.async_response
async def ws_report_panel_state(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with state_transaction(runtime, changed=["wall_panels"]) as _tx:
        panel = runtime["state"].report_panel_state(msg)
    connection.send_result(msg["id"], {"panel": panel, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/set_panel_option", vol.Required("slug"): str, vol.Required("option"): str, vol.Required("value"): bool}
)
@websocket_api.async_response
async def ws_set_panel_option(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with state_transaction(runtime, changed=["wall_panels"], immediate=True) as _tx:
            panel = runtime["state"].set_panel_option(msg["slug"], msg["option"], bool(msg["value"]))
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    connection.send_result(msg["id"], {"panel": panel, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/ack_sentinel_incident",
        vol.Optional("incident_id", default=""): str,
        vol.Optional("dismiss", default=False): bool,
        vol.Optional("clear_resolved", default=False): bool,
    }
)
@websocket_api.async_response
async def ws_ack_sentinel_incident(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with state_transaction(runtime, changed=["sentinel_incidents"]) as _tx:
        incidents = runtime["state"].ack_sentinel_incident(
            incident_id=str(msg.get("incident_id") or "").strip()[:80],
            dismiss=bool(msg.get("dismiss", False)),
            clear_resolved=bool(msg.get("clear_resolved", False)),
        )
    connection.send_result(msg["id"], {"sentinel_incidents": incidents, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/configure_sentinel", vol.Required("action"): str})
@websocket_api.async_response
async def ws_configure_sentinel(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    from .sentinel import SENTINEL_WEBHOOK_PATH, build_synthetic_test_incident, hash_sentinel_secret

    action = str(msg.get("action") or "").strip().lower()
    if action == "generate":
        raw_secret = f"hcsec_{secrets.token_urlsafe(32)}"
        async with state_transaction(runtime, changed=["sentinel_incidents"], immediate=True) as _tx:
            runtime["state"].set_sentinel_secret_sha256(hash_sentinel_secret(raw_secret))
        connection.send_result(msg["id"], {"configured": True, "token": raw_secret, "webhook_path": SENTINEL_WEBHOOK_PATH, "version": runtime["state"].data["version"]})
    elif action == "disable":
        async with state_transaction(runtime, changed=["sentinel_incidents"], immediate=True) as _tx:
            runtime["state"].set_sentinel_secret_sha256("")
        connection.send_result(msg["id"], {"configured": False, "version": runtime["state"].data["version"]})
    elif action == "test":
        async with state_transaction(runtime, changed=["sentinel_incidents"]) as _tx:
            incidents = runtime["state"].ingest_sentinel_incidents([build_synthetic_test_incident()])
        connection.send_result(msg["id"], {"sentinel_incidents": incidents, "version": runtime["state"].data["version"]})
    else:
        connection.send_error(msg["id"], "invalid_format", f"Unsupported action: {action!r}")


async def process_sentinel_grafana_post(hass: HomeAssistant, auth_header: str, raw_body: bytes) -> tuple[int, dict[str, Any]]:
    """Fail-closed constant-time Bearer handler for Grafana webhooks (read-only evidence only)."""
    from .sentinel import normalize_grafana_webhook, verify_sentinel_secret

    runtime = hass.data.get(DOMAIN)
    if not runtime:
        return 503, {"error": "not_loaded"}
    expected_sha = str(runtime["state"].data.get("sentinel_secret_sha256") or "")
    if not expected_sha:
        return 403, {"error": "sentinel_disabled"}
    presented = auth_header[7:].strip() if auth_header.lower().startswith("bearer ") else ""
    if not verify_sentinel_secret(presented, expected_sha):
        return 403, {"error": "unauthorized"}
    if len(raw_body) > 131_072:
        return 413, {"error": "payload_too_large"}
    try:
        payload = json.loads(raw_body.decode("utf-8"))
        ha_states = {
            st.entity_id: {"state": st.state, "friendly_name": (getattr(st, "attributes", {}) or {}).get("friendly_name", "")}
            for st in hass.states.async_all()
        }
        incoming = normalize_grafana_webhook(payload, ha_states=ha_states)
    except (ValueError, UnicodeDecodeError) as err:
        return 400, {"error": str(err)[:160]}
    async with state_transaction(runtime, changed=["sentinel_incidents"]) as _tx:
        incidents = runtime["state"].ingest_sentinel_incidents(incoming)
    return 200, {"ok": True, "count": len(incoming), "total": len(incidents)}


class SentinelGrafanaWebhookView(HomeAssistantView):
    """Authenticated Grafana Alerting webhook endpoint (read-only evidence only)."""

    requires_auth = False
    url = "/api/house_control/sentinel/grafana"
    name = "api:house_control:sentinel_grafana"

    async def post(self, request: Any) -> Any:
        from aiohttp import web

        code, body = await process_sentinel_grafana_post(request.app["hass"], request.headers.get("Authorization", ""), await request.read())
        return web.json_response(body, status=code)


async def _load_recorder_lux_samples(hass: HomeAssistant, entity_id: str, days: int) -> list[float]:
    from datetime import timedelta
    from homeassistant.util import dt as dt_util

    end = dt_util.utcnow()
    start = end - timedelta(days=max(1, min(30, int(days))))
    try:
        from homeassistant.components.recorder import get_instance
        from homeassistant.components.recorder.history import state_changes_during_period

        inst = get_instance(hass)
        if inst is None:
            return []
        hist = await inst.async_add_executor_job(state_changes_during_period, hass, start, end, entity_id, False, True)
    except Exception:
        return []
    samples: list[float] = []
    for st in (hist or {}).get(entity_id, []):
        try:
            v = float(getattr(st, "state", ""))
            if math.isfinite(v) and v >= 0.0:
                samples.append(v)
        except (TypeError, ValueError):
            continue
    return samples


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/calibrate_panel_lux", vol.Required("entity_id"): str, vol.Optional("days", default=7): int, vol.Optional("samples"): list}
)
@websocket_api.async_response
async def ws_calibrate_panel_lux(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    from .panel_state import calibrate_lux_thresholds

    eid = str(msg.get("entity_id") or "").strip()
    if not is_valid_entity_id(eid):
        connection.send_error(msg["id"], "invalid_format", f"Invalid entity_id: {eid}")
        return
    raw_samples = msg.get("samples")
    if isinstance(raw_samples, list):
        samples: list[float] = []
        for x in raw_samples:
            try:
                samples.append(float(x))
            except (TypeError, ValueError):
                continue
    else:
        samples = await _load_recorder_lux_samples(hass, eid, int(msg.get("days", 7)))
    result = calibrate_lux_thresholds(samples)
    result["entity_id"] = eid
    connection.send_result(msg["id"], result)


@websocket_api.websocket_command({vol.Required("type"): "house_control/export_backup"})
@callback
def ws_export_backup(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    connection.send_result(msg["id"], {"backup": runtime["state"].export_backup()})


@websocket_api.websocket_command({vol.Required("type"): "house_control/restore_backup", vol.Required("backup"): dict})
@websocket_api.async_response
async def ws_restore_backup(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with state_transaction(runtime, immediate=True) as tx:
            changed = runtime["state"].restore_backup(msg["backup"])
            for sec in changed:
                tx.mark(sec)
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    from .repairs import async_sync_repairs

    issues = await async_sync_repairs(hass, runtime["state"].data)
    connection.send_result(msg["id"], {"ok": True, "restored": changed, "repair_count": len(issues), "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/audit_repairs"})
@websocket_api.async_response
async def ws_audit_repairs(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    from .repairs import async_sync_repairs

    issues = await async_sync_repairs(hass, runtime["state"].data)
    connection.send_result(msg["id"], {"issues": issues, "count": len(issues)})
