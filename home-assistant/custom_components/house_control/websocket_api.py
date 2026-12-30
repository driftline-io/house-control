"""WebSocket API for House Control dual-mode sync and always-on brain."""

from __future__ import annotations

import hashlib
import json
import math
import secrets
import time
from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant, callback

try:
    from homeassistant.components.http import HomeAssistantView
except ImportError:  # pragma: no cover - lightweight unit test stubs omit http module
    class HomeAssistantView:  # type: ignore[no-redef]
        requires_auth = False
        url = ""
        name = ""

from .brain import is_valid_entity_id, normalize_thermostat, validate_promise
from .const import DOMAIN, MIN_CLIENT_PROTOCOL, PROTOCOL_VERSION
from .light_schedules import normalize_light_schedule
from .store import (
    MAX_LIGHT_SCHEDULES_COUNT,
    MAX_PROMISES_COUNT,
    MAX_THERMOSTATS_COUNT,
    is_user_allowed,
    sanitize_state_for_user,
    validate_shared_config_patch,
)

_NON_ADMIN_RECEIPT_KINDS: frozenset[str] = frozenset({"receipt", "command", "sweep"})
_ADMIN_RECEIPT_KINDS: frozenset[str] = frozenset({"receipt", "command", "sweep", "mutation", "event"})
_RECEIPT_RATE_LIMIT = 30
_RECEIPT_WINDOW_SEC = 60.0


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
    websocket_api.async_register_command(hass, ws_report_panel_state)
    websocket_api.async_register_command(hass, ws_set_panel_option)
    websocket_api.async_register_command(hass, ws_ack_sentinel_incident)
    websocket_api.async_register_command(hass, ws_configure_sentinel)
    websocket_api.async_register_command(hass, ws_calibrate_panel_lux)
    websocket_api.async_register_command(hass, ws_export_backup)
    websocket_api.async_register_command(hass, ws_restore_backup)
    websocket_api.async_register_command(hass, ws_audit_repairs)
    websocket_api.async_register_command(hass, ws_configure_presence)
    websocket_api.async_register_command(hass, ws_record_presence_spot)
    websocket_api.async_register_command(hass, ws_ingest_ble_sightings)
    websocket_api.async_register_command(hass, ws_configure_tv_rooms)
    websocket_api.async_register_command(hass, ws_tv_command)
    websocket_api.async_register_command(hass, ws_configure_surplus_arbiter)
    websocket_api.async_register_command(hass, ws_record_pv_day)
    websocket_api.async_register_command(hass, ws_reset_pv_baseline)
    websocket_api.async_register_command(hass, ws_arm_timed_command)
    websocket_api.async_register_command(hass, ws_cancel_timed_command)
    websocket_api.async_register_command(hass, ws_configure_load_shedding)
    websocket_api.async_register_command(hass, ws_configure_comfort_profiles)
    websocket_api.async_register_command(hass, ws_set_active_comfort_profile)
    websocket_api.async_register_command(hass, ws_get_ledger)
    websocket_api.async_register_command(hass, ws_record_receipt)
    websocket_api.async_register_command(hass, ws_issue_magic_pass)
    websocket_api.async_register_command(hass, ws_revoke_magic_pass)
    websocket_api.async_register_command(hass, ws_list_magic_passes)
    websocket_api.async_register_command(hass, ws_explain_entity)
    websocket_api.async_register_command(hass, ws_search_memory)
    websocket_api.async_register_command(hass, ws_while_you_were_out)
    websocket_api.async_register_command(hass, ws_run_energy_mpc)
    websocket_api.async_register_command(hass, ws_alert_start)
    websocket_api.async_register_command(hass, ws_alert_answer)
    websocket_api.async_register_command(hass, ws_alert_decline)
    websocket_api.async_register_command(hass, ws_alert_hangup)
    websocket_api.async_register_command(hass, ws_alert_cancel)
    websocket_api.async_register_command(hass, ws_alert_run_action)
    websocket_api.async_register_command(hass, ws_alert_list)
    websocket_api.async_register_command(hass, ws_alert_set_diagnostics)
    websocket_api.async_register_command(hass, ws_time)
    websocket_api.async_register_command(hass, ws_alert_report_timing)
    websocket_api.async_register_command(hass, ws_pairing_create)
    websocket_api.async_register_command(hass, ws_pairing_register_device)
    websocket_api.async_register_command(hass, ws_pairing_list_devices)
    websocket_api.async_register_command(hass, ws_pairing_revoke_device)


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
            "protocol_version": PROTOCOL_VERSION,
            "min_client_protocol": MIN_CLIENT_PROTOCOL,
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
                "wall_panels",
                "sentinel",
                "portable_backup",
                "presence_fusion",
                "repairs_audit",
                "lux_calibration",
                "tv_rooms",
                "tv_sleep_timers",
                "mood_sync",
                "surplus_arbiter",
                "pv_health",
                "timed_commands",
                "load_shedding",
                "comfort_profiles",
                "event_ledger",
                "alert_calls",
                "qr_device_pairing",
                "alert_latency_trace",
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    connection.send_result(msg["id"], sanitize_state_for_user(runtime["state"].data, _is_admin(connection)))


@websocket_api.websocket_command({vol.Required("type"): "house_control/subscribe"})
@callback
def ws_subscribe(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    sub_id = msg["id"]
    hub = runtime["push_hub"]
    is_admin = _is_admin(connection)
    connection.subscriptions[sub_id] = hub.subscribe(
        (id(connection), sub_id),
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
        vol.Optional("expected_version"): int,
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        if not _check_expected_version(runtime, connection, msg):
            return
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
        vol.Optional("status", default="done"): str,
        vol.Optional("snooze_until_ms", default=0): int,
    }
)
@websocket_api.async_response
async def ws_ack_baton(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    is_adm = _is_admin(connection)
    uid = _user_id(connection)
    allowed, reason = is_user_allowed(runtime["state"].data, uid, is_adm, sub_view="climate")
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return
    if not is_adm and uid:
        raw_cfg = runtime["state"].data.get("shared_config") or {}
        raw_policies = raw_cfg.get("user_access_policies")
        if raw_policies is None:
            raw_policies = raw_cfg.get("userAccessPolicies")
        if isinstance(raw_policies, list):
            for p in raw_policies:
                if isinstance(p, dict) and bool(p.get("enabled", True)) and str(p.get("user_id") or p.get("userId") or "").strip() == uid:
                    areas = p.get("allowed_area_ids")
                    if areas is None:
                        areas = p.get("allowedAreaIds")
                    if isinstance(areas, list) and len(areas) > 0:
                        connection.send_error(msg["id"], "unauthorized", "Room-scoped users cannot change whole-home comfort profile")
                        return
                    break
    actor = _actor_name(connection)
    async with runtime["lock"]:
        entry = runtime["state"].ack_baton(
            msg["baton_id"].strip()[:120],
            msg["title"].strip()[:160],
            msg["done"],
            actor,
            status=str(msg.get("status", "done")),
            snooze_until_ms=int(msg.get("snooze_until_ms", 0) or 0),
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    is_adm = _is_admin(connection)
    uid = _user_id(connection)
    allowed, reason = is_user_allowed(runtime["state"].data, uid, is_adm, sub_view="climate")
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return
    if not is_adm and uid:
        raw_cfg = runtime["state"].data.get("shared_config") or {}
        raw_policies = raw_cfg.get("user_access_policies")
        if raw_policies is None:
            raw_policies = raw_cfg.get("userAccessPolicies")
        if isinstance(raw_policies, list):
            for p in raw_policies:
                if isinstance(p, dict) and bool(p.get("enabled", True)) and str(p.get("user_id") or p.get("userId") or "").strip() == uid:
                    areas = p.get("allowed_area_ids")
                    if areas is None:
                        areas = p.get("allowedAreaIds")
                    if isinstance(areas, list) and len(areas) > 0:
                        connection.send_error(msg["id"], "unauthorized", "Room-scoped users cannot change whole-home comfort profile")
                        return
                    break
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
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
        vol.Optional("expected_version"): int,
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        if not _check_expected_version(runtime, connection, msg):
            return
        promises = runtime["state"].sync_promises(validated)
        await runtime["save"]()
    runtime["notify"](["promises"])
    connection.send_result(msg["id"], {"count": len(promises), "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/sync_thermostats",
        vol.Required("thermostats"): list,
        vol.Optional("expected_version"): int,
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        if not _check_expected_version(runtime, connection, msg):
            return
        thermostats = runtime["state"].sync_thermostats(validated)
        await runtime["save"]()
    runtime["notify"](["thermostats"])
    connection.send_result(msg["id"], {"count": len(thermostats), "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/sync_light_schedules",
        vol.Required("schedules"): list,
        vol.Optional("expected_version"): int,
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        if not _check_expected_version(runtime, connection, msg):
            return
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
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
    safe_cfg: dict[str, Any] = {}
    for k in ("fuse_amps", "limit_amps", "cheap_threshold", "car_threshold", "gas_price"):
        if k in raw and raw[k] is not None:
            v = raw[k]
            if isinstance(v, bool) or not isinstance(v, (int, float)) or not math.isfinite(float(v)):
                connection.send_error(msg["id"], "invalid_format", f"Invalid numeric field {k!r}")
                return
            safe_cfg[k] = float(v)
    for k in ("gas_sensor", "spot_sensor"):
        if k in raw and raw[k] is not None:
            s = str(raw[k]).strip()[:160]
            if s and not is_valid_entity_id(s):
                connection.send_error(msg["id"], "invalid_format", f"Invalid entity_id for {k!r}")
                return
            safe_cfg[k] = s
    if "phase_entities" in raw and raw["phase_entities"] is not None:
        raw_phases = raw["phase_entities"]
        if not isinstance(raw_phases, list) or len(raw_phases) > 6:
            connection.send_error(msg["id"], "invalid_format", "Invalid phase_entities list")
            return
        clean_phases: list[str] = []
        for item in raw_phases:
            s = str(item).strip()[:160]
            if s and not is_valid_entity_id(s):
                connection.send_error(msg["id"], "invalid_format", f"Invalid phase entity_id: {s!r}")
                return
            if s:
                clean_phases.append(s)
        safe_cfg["phase_entities"] = clean_phases
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        entries = runtime["state"].record_kept_quiet(
            {
                "rule_id": msg["rule_id"].strip()[:64],
                "rule_title": msg["rule_title"].strip()[:120],
                "reason_code": msg["reason_code"].strip()[:48],
                "reason_text": msg.get("reason_text", "").strip()[:160],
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
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        windows = runtime["state"].set_automation_respect(
            msg["rule_key"].strip()[:80],
            msg["rule_title"].strip()[:120],
            bool(msg["paused"]),
        )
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
        max(0, min(64, int(msg.get("room_speaker_count", 0)))),
        max(0, min(64, int(msg.get("phone_target_count", 0)))),
        valves[:16],
        valve_ms,
    )
    connection.send_result(msg["id"], {"rehearsal": report})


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
async def ws_report_panel_state(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        panel = runtime["state"].report_panel_state(msg)
        await runtime["save"]()
    runtime["notify"](["wall_panels"])
    connection.send_result(msg["id"], {"panel": panel, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/set_panel_option",
        vol.Required("slug"): str,
        vol.Required("option"): str,
        vol.Required("value"): bool,
    }
)
@websocket_api.async_response
async def ws_set_panel_option(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with runtime["lock"]:
            panel = runtime["state"].set_panel_option(msg["slug"], msg["option"], bool(msg["value"]))
            await runtime["save"]()
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime["notify"](["wall_panels"])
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
async def ws_ack_sentinel_incident(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        incidents = runtime["state"].ack_sentinel_incident(
            incident_id=str(msg.get("incident_id") or "").strip()[:80],
            dismiss=bool(msg.get("dismiss", False)),
            clear_resolved=bool(msg.get("clear_resolved", False)),
        )
        await runtime["save"]()
    runtime["notify"](["sentinel_incidents"])
    connection.send_result(msg["id"], {"sentinel_incidents": incidents, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/configure_sentinel",
        vol.Required("action"): str,
    }
)
@websocket_api.async_response
async def ws_configure_sentinel(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    from .sentinel import (
        SENTINEL_WEBHOOK_PATH,
        build_synthetic_test_incident,
        hash_sentinel_secret,
    )

    action = str(msg.get("action") or "").strip().lower()
    if action == "generate":
        raw_secret = f"hcsec_{secrets.token_urlsafe(32)}"
        digest = hash_sentinel_secret(raw_secret)
        async with runtime["lock"]:
            runtime["state"].set_sentinel_secret_sha256(digest)
            await runtime["save"]()
        runtime["notify"](["sentinel_incidents"])
        connection.send_result(
            msg["id"],
            {
                "configured": True,
                "token": raw_secret,
                "webhook_path": SENTINEL_WEBHOOK_PATH,
                "version": runtime["state"].data["version"],
            },
        )
    elif action == "disable":
        async with runtime["lock"]:
            runtime["state"].set_sentinel_secret_sha256("")
            await runtime["save"]()
        runtime["notify"](["sentinel_incidents"])
        connection.send_result(msg["id"], {"configured": False, "version": runtime["state"].data["version"]})
    elif action == "test":
        inc = build_synthetic_test_incident()
        async with runtime["lock"]:
            incidents = runtime["state"].ingest_sentinel_incidents([inc])
            await runtime["save"]()
        runtime["notify"](["sentinel_incidents"])
        connection.send_result(msg["id"], {"sentinel_incidents": incidents, "version": runtime["state"].data["version"]})
    else:
        connection.send_error(msg["id"], "invalid_format", f"Unsupported action: {action!r}")


async def process_sentinel_grafana_post(
    hass: HomeAssistant,
    auth_header: str,
    raw_body: bytes,
) -> tuple[int, dict[str, Any]]:
    """Fail-closed constant-time Bearer handler for Grafana webhooks (never executes mutating tools)."""
    from .sentinel import normalize_grafana_webhook, verify_sentinel_secret

    runtime = hass.data.get(DOMAIN)
    if not runtime:
        return 503, {"error": "not_loaded"}
    expected_sha = str(runtime["state"].data.get("sentinel_secret_sha256") or "")
    if not expected_sha:
        return 403, {"error": "sentinel_disabled"}
    presented = ""
    if auth_header.lower().startswith("bearer "):
        presented = auth_header[7:].strip()
    if not verify_sentinel_secret(presented, expected_sha):
        return 403, {"error": "unauthorized"}
    if len(raw_body) > 131_072:
        return 413, {"error": "payload_too_large"}
    try:
        payload = json.loads(raw_body.decode("utf-8"))
        ha_states = {
            st.entity_id: {
                "state": st.state,
                "friendly_name": (getattr(st, "attributes", {}) or {}).get("friendly_name", ""),
            }
            for st in hass.states.async_all()
        }
        incoming = normalize_grafana_webhook(payload, ha_states=ha_states)
    except (ValueError, UnicodeDecodeError) as err:
        return 400, {"error": str(err)[:160]}

    async with runtime["lock"]:
        incidents = runtime["state"].ingest_sentinel_incidents(incoming)
        await runtime["save"]()
    runtime["notify"](["sentinel_incidents"])
    return 200, {"ok": True, "count": len(incoming), "total": len(incidents)}


class SentinelGrafanaWebhookView(HomeAssistantView):
    """Authenticated Grafana Alerting webhook endpoint (read-only evidence only)."""

    requires_auth = False
    url = "/api/house_control/sentinel/grafana"
    name = "api:house_control:sentinel_grafana"

    async def post(self, request: Any) -> Any:
        from aiohttp import web

        hass = request.app["hass"]
        auth_header = request.headers.get("Authorization", "")
        raw_body = await request.read()
        code, body = await process_sentinel_grafana_post(hass, auth_header, raw_body)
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
        hist = await inst.async_add_executor_job(
            state_changes_during_period, hass, start, end, entity_id, False, True
        )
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
    {
        vol.Required("type"): "house_control/calibrate_panel_lux",
        vol.Required("entity_id"): str,
        vol.Optional("days", default=7): int,
        vol.Optional("samples"): list,
    }
)
@websocket_api.async_response
async def ws_calibrate_panel_lux(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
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
        samples = []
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
def ws_export_backup(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    connection.send_result(msg["id"], {"backup": runtime["state"].export_backup()})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/restore_backup",
        vol.Required("backup"): dict,
    }
)
@websocket_api.async_response
async def ws_restore_backup(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with runtime["lock"]:
            changed = runtime["state"].restore_backup(msg["backup"])
            await runtime["save"]()
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    if changed:
        runtime["notify"](changed)
    from .repairs import async_sync_repairs

    issues = await async_sync_repairs(hass, runtime["state"].data)
    connection.send_result(
        msg["id"],
        {
            "ok": True,
            "restored": changed,
            "repair_count": len(issues),
            "version": runtime["state"].data["version"],
        },
    )


@websocket_api.websocket_command({vol.Required("type"): "house_control/audit_repairs"})
@websocket_api.async_response
async def ws_audit_repairs(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    from .repairs import async_sync_repairs

    issues = await async_sync_repairs(hass, runtime["state"].data)
    connection.send_result(msg["id"], {"issues": issues, "count": len(issues)})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/configure_presence",
        vol.Required("config"): dict,
    }
)
@websocket_api.async_response
async def ws_configure_presence(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with runtime["lock"]:
            cfg = runtime["state"].configure_presence(msg["config"])
            await runtime["save"]()
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime["notify"](["presence_state"])
    from .repairs import async_sync_repairs

    await async_sync_repairs(hass, runtime["state"].data)
    connection.send_result(msg["id"], {"presence_config": cfg, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/record_presence_spot",
        vol.Required("area_id"): str,
        vol.Required("readings"): dict,
        vol.Optional("spot_index"): int,
    }
)
@websocket_api.async_response
async def ws_record_presence_spot(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        clean_readings: dict[str, float] = {}
        for rk, rv in (msg["readings"] or {}).items():
            fv = float(rv)
            if not math.isfinite(fv):
                raise ValueError("Reading must be finite")
            clean_readings[str(rk)] = fv
        async with runtime["lock"]:
            area = runtime["state"].record_presence_spot(
                str(msg["area_id"]).strip()[:80],
                clean_readings,
                spot_index=msg.get("spot_index"),
            )
            await runtime["save"]()
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime["notify"](["presence_state"])
    connection.send_result(msg["id"], {"area": area, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/ingest_ble_sightings",
        vol.Required("sightings"): list,
    }
)
@websocket_api.async_response
async def ws_ingest_ble_sightings(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    ha_states = {
        st.entity_id: {"state": st.state, "attributes": dict(getattr(st, "attributes", {}) or {})}
        for st in hass.states.async_all()
    }
    own_ids = set(runtime.get("own_entity_ids") or set())
    try:
        async with runtime["lock"]:
            p_state, filtered = runtime["state"].ingest_ble_sightings(msg["sightings"], ha_states, own_entity_ids=own_ids)
            await runtime["save"]()
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime["notify"](["presence_state"])
    connection.send_result(
        msg["id"],
        {
            "presence_state": p_state,
            "filtered_count": len(filtered),
            "version": runtime["state"].data["version"],
        },
    )


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/configure_tv_rooms",
        vol.Required("config"): dict,
        vol.Optional("expected_version"): int,
    }
)
@websocket_api.async_response
async def ws_configure_tv_rooms(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with runtime["lock"]:
            if not _check_expected_version(runtime, connection, msg):
                return
            cfg = runtime["state"].configure_tv_rooms(msg["config"])
            await runtime["save"]()
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime["notify"](["tv_rooms"])
    from .repairs import async_sync_repairs

    await async_sync_repairs(hass, runtime["state"].data)
    connection.send_result(msg["id"], {"tv_rooms": cfg, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/tv_command",
        vol.Required("room_id"): str,
        vol.Required("action"): str,
        vol.Optional("param"): vol.Any(str, int, float, bool),
    }
)
@websocket_api.async_response
async def ws_tv_command(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    from .tv_rooms import TvRoomManager, resolve_bookmark_by_query, resolve_room_favorites, tv_power_truth

    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    rid = str(msg["room_id"]).strip()[:64]
    action = str(msg["action"]).strip().lower()
    param = msg.get("param")
    tv_cfg = runtime["state"].data.get("tv_rooms") or {}
    room = next((r for r in (tv_cfg.get("rooms") or []) if r.get("room_id") == rid), None)
    if room is None:
        connection.send_error(msg["id"], "not_found", f"TV room '{rid}' not found")
        return
    allowed, reason = is_user_allowed(
        runtime["state"].data,
        _user_id(connection),
        _is_admin(connection),
        area_id=room.get("area_id"),
        sub_view="media",
    )
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return

    tv_mgr = runtime.get("tv_manager") or TvRoomManager(
        call_service=lambda d, s, data: hass.services.async_call(d, s, data, blocking=False),
        get_state=lambda eid: (
            (lambda st: {"state": st.state, "attributes": dict(st.attributes)} if st else None)(hass.states.get(eid))
        ),
    )

    if action == "sleep_timer":
        try:
            raw_mins = 30 if param is None else int(param)
        except (ValueError, TypeError, OverflowError):
            connection.send_error(msg["id"], "invalid_format", "Invalid sleep_timer minutes")
            return
        if raw_mins <= 0:
            async with runtime["lock"]:
                cleared = runtime["state"].clear_tv_sleep_timer(rid)
                if cleared:
                    await runtime["save"]()
            if cleared:
                runtime["notify"](["tv_sleep_timers"])
            connection.send_result(msg["id"], {"ok": True, "cleared": cleared, "version": runtime["state"].data["version"]})
            return
        mins = max(1, min(240, raw_mins))
        async with runtime["lock"]:
            entry = runtime["state"].arm_tv_sleep_timer(rid, mins, actor=_actor_name(connection))
            await runtime["save"]()
        runtime["notify"](["tv_sleep_timers"])
        connection.send_result(msg["id"], {"ok": True, "sleep_timer": entry, "version": runtime["state"].data["version"]})
        return

    if action == "clear_sleep_timer":
        async with runtime["lock"]:
            cleared = runtime["state"].clear_tv_sleep_timer(rid)
            if cleared:
                await runtime["save"]()
        if cleared:
            runtime["notify"](["tv_sleep_timers"])
        connection.send_result(msg["id"], {"ok": True, "cleared": cleared, "version": runtime["state"].data["version"]})
        return

    if action == "key":
        ok = await tv_mgr.send_key(room, str(param or ""))
        connection.send_result(msg["id"], {"ok": ok, "action": "key"})
        return

    if action == "volume":
        try:
            vol_pct = float(0 if param is None else param)
            if not math.isfinite(vol_pct):
                raise ValueError("Non-finite volume")
            clamped = await tv_mgr.set_volume_capped(room, vol_pct)
        except (ValueError, TypeError, OverflowError) as err:
            connection.send_error(msg["id"], "invalid_format", str(err))
            return
        connection.send_result(msg["id"], {"ok": True, "clamped_volume_pct": clamped})
        return

    if action == "volume_step":
        try:
            delta = float(0 if param is None else param)
            if not math.isfinite(delta):
                raise ValueError("Non-finite volume_step")
        except (ValueError, TypeError, OverflowError) as err:
            connection.send_error(msg["id"], "invalid_format", str(err))
            return
        audio_eid = str(room.get("audio_entity") or room.get("tv_entity") or room.get("streamer_media") or "").strip()
        cur_st = hass.states.get(audio_eid) if audio_eid else None
        cur_lvl = (cur_st.attributes.get("volume_level") if cur_st else None)
        if isinstance(cur_lvl, (int, float)) and not isinstance(cur_lvl, bool) and math.isfinite(float(cur_lvl)):
            clamped = await tv_mgr.set_volume_capped(room, float(cur_lvl) * 100.0 + delta)
            connection.send_result(msg["id"], {"ok": True, "clamped_volume_pct": clamped})
            return
        if audio_eid:
            svc = "volume_up" if delta >= 0 else "volume_down"
            await hass.services.async_call("media_player", svc, {"entity_id": audio_eid}, blocking=False)
        connection.send_result(msg["id"], {"ok": bool(audio_eid), "action": "volume_step"})
        return

    if action == "mute":
        audio_eid = str(room.get("audio_entity") or room.get("tv_entity") or room.get("streamer_media") or "").strip()
        muted_val = (
            param.strip().lower() not in ("false", "0", "off", "no", "")
            if isinstance(param, str)
            else bool(param)
        )
        if audio_eid:
            await hass.services.async_call("media_player", "volume_mute", {"entity_id": audio_eid, "is_volume_muted": muted_val}, blocking=False)
        connection.send_result(msg["id"], {"ok": bool(audio_eid), "is_volume_muted": muted_val})
        return

    if action == "digits":
        digits = "".join(ch for ch in str(param or "") if ch.isdigit())[:8]
        if not digits:
            connection.send_error(msg["id"], "invalid_format", "No channel digits provided")
            return
        media_eid = str(room.get("streamer_media") or room.get("tv_entity") or "").strip()
        if media_eid:
            await hass.services.async_call(
                "media_player",
                "play_media",
                {"entity_id": media_eid, "media_content_id": digits, "media_content_type": "channel"},
                blocking=False,
            )
        else:
            for ch in digits:
                await tv_mgr.send_key(room, ch)
        connection.send_result(msg["id"], {"ok": bool(media_eid or room.get("streamer_remote")), "digits": digits})
        return

    if action == "source":
        tv_eid = str(room.get("tv_entity") or room.get("streamer_media") or "").strip()
        if tv_eid and param:
            await hass.services.async_call("media_player", "select_source", {"entity_id": tv_eid, "source": str(param)[:64]}, blocking=False)
        connection.send_result(msg["id"], {"ok": bool(tv_eid and param)})
        return

    if action == "power_off":
        await tv_mgr.power_off_room(room)
        connection.send_result(msg["id"], {"ok": True, "action": "power_off"})
        return

    if action == "power_on":
        tv_eid = str(room.get("tv_entity") or room.get("streamer_media") or "").strip()
        if bool(room.get("tv_wake_via_streamer_cec")):
            woke = await tv_mgr.wake_via_cec(room)
            connection.send_result(msg["id"], {"ok": woke, "action": "cec_wake"})
            return
        if tv_eid:
            await hass.services.async_call("media_player", "turn_on", {"entity_id": tv_eid}, blocking=False)
        connection.send_result(msg["id"], {"ok": bool(tv_eid), "action": "power_on"})
        return

    if action in ("favorite", "bookmark"):
        favs = resolve_room_favorites(room, list(tv_cfg.get("household_favorites") or []))
        bm = resolve_bookmark_by_query(str(param or ""), favs)
        if not bm:
            connection.send_error(msg["id"], "not_found", "TV bookmark not found")
            return
        media_eid = str(room.get("streamer_media") or room.get("tv_entity") or "").strip()
        if media_eid:
            if bm["kind"] == "youtube":
                await hass.services.async_call(
                    "media_player",
                    "play_media",
                    {"entity_id": media_eid, "media_content_id": f"https://www.youtube.com/watch?v={bm['target']}", "media_content_type": "url"},
                    blocking=False,
                )
            elif bm["kind"] == "app":
                await hass.services.async_call("media_player", "select_source", {"entity_id": media_eid, "source": bm["target"]}, blocking=False)
            else:
                await hass.services.async_call(
                    "media_player",
                    "play_media",
                    {"entity_id": media_eid, "media_content_id": bm["target"], "media_content_type": "channel"},
                    blocking=False,
                )
        ha_states = {st.entity_id: {"state": st.state} for st in hass.states.async_all()}
        connection.send_result(msg["id"], {"ok": bool(media_eid), "bookmark": bm, "truth": tv_power_truth(room, ha_states)})
        return

    connection.send_error(msg["id"], "invalid_format", f"Unsupported tv_command action: {action!r}")


@websocket_api.websocket_command({vol.Required("type"): "house_control/configure_surplus_arbiter", vol.Required("config"): dict, vol.Optional("expected_version"): int})
@websocket_api.async_response
async def ws_configure_surplus_arbiter(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with runtime["lock"]:
            if not _check_expected_version(runtime, connection, msg):
                return
            res = runtime["state"].configure_surplus_arbiter(msg["config"])
            await runtime["save"]()
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime["notify"](["surplus_arbiter"])
    connection.send_result(msg["id"], {"surplus_arbiter": res, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/record_pv_day", vol.Required("day"): dict})
@websocket_api.async_response
async def ws_record_pv_day(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with runtime["lock"]:
            res = runtime["state"].record_pv_day(msg["day"])
            await runtime["save"]()
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime["notify"](["pv_health"])
    connection.send_result(msg["id"], {"pv_health": res, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/reset_pv_baseline", vol.Required("reset_date_iso"): str})
@websocket_api.async_response
async def ws_reset_pv_baseline(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        res = runtime["state"].reset_pv_baseline(msg["reset_date_iso"])
        await runtime["save"]()
    runtime["notify"](["pv_health"])
    connection.send_result(msg["id"], {"pv_health": res, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/arm_timed_command", vol.Required("command"): dict})
@websocket_api.async_response
async def ws_arm_timed_command(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    raw_cmd = dict(msg["command"])
    eid = str(raw_cmd.get("entity_id") or "").strip().lower()
    dom = eid.split(".", 1)[0]
    revert_svc = str(raw_cmd.get("revert_service") or "turn_off").strip().lower()
    if not _is_admin(connection) and (
        dom in ("cover", "switch") or (dom == "climate" and revert_svc not in ("turn_off", "set_hvac_mode"))
    ):
        connection.send_error(msg["id"], "unauthorized", "Admin required for timed cover/switch commands")
        return
    allowed, reason = is_user_allowed(
        runtime["state"].data,
        _user_id(connection),
        _is_admin(connection),
        area_id=_resolve_entity_area_id(hass, eid),
        entity_id=eid,
        sub_view="climate" if dom == "climate" else "lights" if dom == "light" else None,
    )
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return
    try:
        async with runtime["lock"]:
            entry = runtime["state"].arm_timed_command(raw_cmd, actor=_actor_name(connection))
            await runtime["save"]()
    except (ValueError, TypeError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime["notify"](["timed_commands"])
    connection.send_result(msg["id"], {"timed_command": entry, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/cancel_timed_command", vol.Required("entity_id"): str})
@websocket_api.async_response
async def ws_cancel_timed_command(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    eid = str(msg["entity_id"]).strip().lower()
    if not _is_admin(connection) and eid.startswith(("cover.", "switch.")):
        connection.send_error(msg["id"], "unauthorized", "Admin required to cancel timed cover/switch commands")
        return
    dom = eid.split(".", 1)[0]
    allowed, reason = is_user_allowed(
        runtime["state"].data,
        _user_id(connection),
        _is_admin(connection),
        area_id=_resolve_entity_area_id(hass, eid),
        entity_id=eid,
        sub_view="climate" if dom == "climate" else "lights" if dom == "light" else None,
    )
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return
    async with runtime["lock"]:
        ok = runtime["state"].cancel_timed_command(eid)
        if ok:
            await runtime["save"]()
    if ok:
        runtime["notify"](["timed_commands"])
    connection.send_result(msg["id"], {"ok": ok, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/configure_load_shedding", vol.Required("config"): dict, vol.Optional("expected_version"): int})
@websocket_api.async_response
async def ws_configure_load_shedding(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with runtime["lock"]:
            if not _check_expected_version(runtime, connection, msg):
                return
            res = runtime["state"].configure_load_shedding(msg["config"])
            await runtime["save"]()
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime["notify"](["load_shedding"])
    connection.send_result(msg["id"], {"load_shedding": res, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/configure_comfort_profiles", vol.Required("profiles"): list, vol.Optional("expected_version"): int})
@websocket_api.async_response
async def ws_configure_comfort_profiles(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        if not _check_expected_version(runtime, connection, msg):
            return
        res = runtime["state"].configure_comfort_profiles(msg["profiles"])
        await runtime["save"]()
    runtime["notify"](["comfort_profiles"])
    connection.send_result(msg["id"], {"comfort_profiles": res, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/set_active_comfort_profile",
        vol.Required("profile_id"): str,
    }
)
@websocket_api.async_response
async def ws_set_active_comfort_profile(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    is_adm = _is_admin(connection)
    uid = _user_id(connection)
    allowed, reason = is_user_allowed(runtime["state"].data, uid, is_adm, sub_view="climate")
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return
    if not is_adm and uid:
        raw_cfg = runtime["state"].data.get("shared_config") or {}
        raw_policies = raw_cfg.get("user_access_policies")
        if raw_policies is None:
            raw_policies = raw_cfg.get("userAccessPolicies")
        if isinstance(raw_policies, list):
            for p in raw_policies:
                if isinstance(p, dict) and bool(p.get("enabled", True)) and str(p.get("user_id") or p.get("userId") or "").strip() == uid:
                    areas = p.get("allowed_area_ids")
                    if areas is None:
                        areas = p.get("allowedAreaIds")
                    if isinstance(areas, list) and len(areas) > 0:
                        connection.send_error(msg["id"], "unauthorized", "Room-scoped users cannot change whole-home comfort profile")
                        return
                    break
    actor = _actor_name(connection)
    async with runtime["lock"]:
        active = runtime["state"].set_active_comfort_profile(msg["profile_id"], actor)
        await runtime["save"]()
    runtime["notify"](["comfort_profiles"])
    connection.send_result(
        msg["id"],
        {"active_comfort_profile": active, "version": runtime["state"].data["version"]},
    )


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/get_ledger",
        vol.Optional("limit", default=50): int,
        vol.Optional("kind"): str,
        vol.Optional("include_summary", default=True): bool,
    }
)
@websocket_api.async_response
async def ws_get_ledger(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    ledger = runtime.get("ledger")
    if ledger is None:
        connection.send_result(msg["id"], {"events": [], "summary": None})
        return
    limit = int(msg.get("limit", 50))
    kind = msg.get("kind")
    include_summary = bool(msg.get("include_summary", True))

    def _read() -> tuple[list[dict[str, Any]], dict[str, Any] | None]:
        evs = ledger.query(limit=limit, kind=kind)
        summ = ledger.reliability_summary() if include_summary else None
        return evs, summ

    if hasattr(hass, "async_add_executor_job"):
        events, summary = await hass.async_add_executor_job(_read)
    else:
        events, summary = _read()
    connection.send_result(msg["id"], {"events": events, "summary": summary})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/record_receipt",
        vol.Required("kind"): str,
        vol.Required("entity_id"): str,
        vol.Required("status"): str,
        vol.Optional("latency_ms"): vol.Any(int, None),
        vol.Optional("detail"): dict,
    }
)
@websocket_api.async_response
async def ws_record_receipt(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    kind = str(msg["kind"]).strip().lower()[:64]
    is_adm = _is_admin(connection)
    allowed_kinds = _ADMIN_RECEIPT_KINDS if is_adm else _NON_ADMIN_RECEIPT_KINDS
    if kind not in allowed_kinds:
        connection.send_error(msg["id"], "unauthorized", f"Receipt kind '{kind}' is not permitted")
        return
    ledger = runtime.get("ledger")
    if ledger is None:
        connection.send_result(msg["id"], {"ok": False, "reason": "ledger_unavailable"})
        return
    actor = _actor_name(connection)
    uid = _user_id(connection) or actor
    now_mono = time.monotonic()
    rate_map: dict[str, list[float]] = runtime.setdefault("receipt_rate", {})
    if len(rate_map) > 256:
        stale_keys = [k for k, ts_list in rate_map.items() if not ts_list or (now_mono - ts_list[-1]) > _RECEIPT_WINDOW_SEC]
        for k in stale_keys:
            rate_map.pop(k, None)
    recent = [ts for ts in rate_map.get(uid, []) if (now_mono - ts) < _RECEIPT_WINDOW_SEC]
    if len(recent) >= _RECEIPT_RATE_LIMIT:
        rate_map[uid] = recent
        connection.send_error(msg["id"], "rate_limited", "Receipt rate limit exceeded")
        return
    recent.append(now_mono)
    rate_map[uid] = recent
    entity_id = str(msg["entity_id"]).strip()[:160]
    status = str(msg["status"]).strip()[:32]
    latency_ms = msg.get("latency_ms")
    detail = msg.get("detail") if isinstance(msg.get("detail"), dict) else {}

    def _write() -> int:
        return ledger.append(
            kind=kind,
            actor=actor,
            entity_id=entity_id,
            status=status,
            latency_ms=latency_ms,
            detail=detail,
        )

    if hasattr(hass, "async_add_executor_job"):
        row_id = await hass.async_add_executor_job(_write)
    else:
        row_id = _write()
    connection.send_result(msg["id"], {"ok": True, "id": row_id})


# ---------------------------------------------------------------------------
# Wave 3: Tap-to-Enter Magic Pass (WS + Zero-Install HTTP Portal/Action Views)
# ---------------------------------------------------------------------------


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/issue_magic_pass",
        vol.Required("spec"): dict,
    }
)
@websocket_api.async_response
async def ws_issue_magic_pass(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    from .magic_pass import public_pass_summary
    try:
        async with runtime["lock"]:
            rec, token = runtime["state"].issue_magic_pass(msg["spec"])
            await runtime["save"]()
    except (ValueError, TypeError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime["notify"](["magic_passes"])
    connection.send_result(msg["id"], {"pass": public_pass_summary(rec), "token": token, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/revoke_magic_pass",
        vol.Required("pass_id"): str,
    }
)
@websocket_api.async_response
async def ws_revoke_magic_pass(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with runtime["lock"]:
        ok = runtime["state"].revoke_magic_pass(str(msg["pass_id"]))
        if ok:
            await runtime["save"]()
    if ok:
        runtime["notify"](["magic_passes"])
    connection.send_result(msg["id"], {"ok": ok, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/list_magic_passes"})
@callback
def ws_list_magic_passes(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    from .magic_pass import public_pass_summary
    passes = [public_pass_summary(v) for v in (runtime["state"].data.get("magic_passes") or {}).values() if isinstance(v, dict)]
    connection.send_result(msg["id"], {"magic_passes": passes})


async def process_magic_pass_action(
    hass: HomeAssistant,
    token: str,
    payload: dict[str, Any],
) -> tuple[int, dict[str, Any]]:
    from .magic_pass import authorize_magic_pass_action, verify_magic_pass
    runtime = hass.data.get(DOMAIN)
    if not runtime:
        return 503, {"error": "not_loaded"}
    state = runtime["state"]
    secret_hex = str(state.data.get("magic_pass_secret_hex") or "")
    rec, err = verify_magic_pass(secret_hex, state.data.get("magic_passes") or {}, token)
    if rec is None:
        return 403, {"error": err}
    action = str((payload or {}).get("action") or "").strip().lower()
    if action == "asleep":
        async with runtime["lock"]:
            state.mark_magic_pass_asleep(rec["pass_id"])
            await runtime["save"]()
        runtime["notify"](["magic_passes"])
        if hasattr(hass, "bus") and hasattr(hass.bus, "async_fire"):
            hass.bus.async_fire("house_control_magic_pass_event", {"pass_id": rec["pass_id"], "event": "asleep", "label": rec.get("label")})
        return 200, {"ok": True, "message": "Marked kids asleep ✓"}
    if action == "checkout":
        async with runtime["lock"]:
            ended = state.mark_magic_pass_checkout(rec["pass_id"])
            await runtime["save"]()
        runtime["notify"](["magic_passes"])
        if ended and ended.get("checkout_sweep", True):
            area_set = {str(a).strip().lower() for a in (ended.get("area_ids") or [])}
            for st in hass.states.async_all():
                dom = st.entity_id.split(".", 1)[0]
                if dom in ("light", "climate") and st.state not in ("off", "unavailable", "unknown"):
                    ea = (_resolve_entity_area_id(hass, st.entity_id) or "").strip().lower()
                    if ea and ea in area_set:
                        await hass.services.async_call(dom, "turn_off", {"entity_id": st.entity_id}, blocking=False)
        return 200, {"ok": True, "message": "Checked out — pass ended"}
    if action == "service":
        dom = str(payload.get("domain") or "")
        svc = str(payload.get("service") or "")
        eid = str(payload.get("entity_id") or "")
        raw_data = payload.get("data") if isinstance(payload.get("data"), dict) else {}
        ent_area = _resolve_entity_area_id(hass, eid)
        ok, safe_data, reason = authorize_magic_pass_action(rec, dom, svc, eid, raw_data, ent_area)
        if not ok:
            return 403, {"error": reason}
        await hass.services.async_call(dom, svc, safe_data, blocking=False)
        return 200, {"ok": True, "message": "Updated"}
    return 400, {"error": "Unsupported action"}


class MagicPassPortalView(HomeAssistantView):
    """Zero-install mobile HTML portal for Tap-to-Enter Magic Passes."""

    requires_auth = False
    url = "/api/house_control/pass/{token}"
    name = "api:house_control:magic_pass_portal"

    async def get(self, request: Any, token: str) -> Any:
        from aiohttp import web
        from .magic_pass import ALLOWED_MAGIC_PASS_DOMAINS, render_magic_pass_html, verify_magic_pass

        hass = request.app["hass"]
        runtime = hass.data.get(DOMAIN)
        if not runtime:
            return web.Response(text="House Control unavailable", status=503)
        state = runtime["state"]
        rec, err = verify_magic_pass(str(state.data.get("magic_pass_secret_hex") or ""), state.data.get("magic_passes") or {}, token)
        headers = {"Content-Security-Policy": "default-src 'self' 'unsafe-inline'; frame-ancestors 'none'", "Cache-Control": "no-store"}
        if rec is None:
            return web.Response(text=f"<!doctype html><html><body><h3>Pass unavailable</h3><p>{err}</p></body></html>", content_type="text/html", status=403, headers=headers)
        area_set = {str(a).strip().lower() for a in (rec.get("area_ids") or [])}
        ent_allow = {str(e).strip().lower() for e in (rec.get("entity_ids") or [])}
        scoped: list[dict[str, Any]] = []
        for st in hass.states.async_all():
            dom = st.entity_id.split(".", 1)[0]
            if dom not in ALLOWED_MAGIC_PASS_DOMAINS:
                continue
            ea = (_resolve_entity_area_id(hass, st.entity_id) or "").strip().lower()
            if ea not in area_set:
                continue
            if ent_allow and st.entity_id.lower() not in ent_allow:
                continue
            attrs = dict(getattr(st, "attributes", {}) or {})
            scoped.append({"entity_id": st.entity_id, "name": attrs.get("friendly_name") or st.entity_id, "state": st.state, "temperature": attrs.get("temperature")})
        home_name = str((state.data.get("shared_config") or {}).get("home_name") or "House Control")
        return web.Response(text=render_magic_pass_html(rec, scoped, token, home_name), content_type="text/html", headers=headers)


class MagicPassActionView(HomeAssistantView):
    """Scoped JSON action endpoint for Tap-to-Enter Magic Passes."""

    requires_auth = False
    url = "/api/house_control/pass/{token}/action"
    name = "api:house_control:magic_pass_action"

    async def post(self, request: Any, token: str) -> Any:
        from aiohttp import web

        hass = request.app["hass"]
        try:
            body = await request.json()
        except Exception:
            return web.json_response({"error": "invalid_json"}, status=400)
        code, resp = await process_magic_pass_action(hass, token, body if isinstance(body, dict) else {})
        return web.json_response(resp, status=code)


# ---------------------------------------------------------------------------
# Wave 4: House Memory Black Box & 48-Step Energy MPC
# ---------------------------------------------------------------------------


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/explain_entity",
        vol.Required("entity_id"): str,
        vol.Optional("limit", default=12): int,
    }
)
@websocket_api.async_response
async def ws_explain_entity(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    eid = str(msg["entity_id"]).strip().lower()[:160]
    allowed, reason = is_user_allowed(runtime["state"].data, _user_id(connection), _is_admin(connection), area_id=_resolve_entity_area_id(hass, eid), entity_id=eid)
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return
    ledger = runtime.get("ledger")
    if ledger is None:
        connection.send_result(msg["id"], {"entity_id": eid, "events": [], "causal_chain": [], "summary": "Ledger unavailable"})
        return
    limit = int(msg.get("limit", 12))
    res = await hass.async_add_executor_job(ledger.explain_entity, eid, limit) if hasattr(hass, "async_add_executor_job") else ledger.explain_entity(eid, limit)
    connection.send_result(msg["id"], res)


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/search_memory",
        vol.Required("query"): str,
        vol.Optional("limit", default=30): int,
    }
)
@websocket_api.async_response
async def ws_search_memory(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    ledger = runtime.get("ledger")
    if ledger is None:
        connection.send_result(msg["id"], {"events": []})
        return
    q = str(msg["query"]).strip()[:100]
    limit = int(msg.get("limit", 30))
    events = await hass.async_add_executor_job(ledger.search, q, limit) if hasattr(hass, "async_add_executor_job") else ledger.search(q, limit)
    connection.send_result(msg["id"], {"events": events})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/while_you_were_out",
        vol.Required("since_ms"): int,
        vol.Optional("limit", default=40): int,
    }
)
@websocket_api.async_response
async def ws_while_you_were_out(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    ledger = runtime.get("ledger")
    if ledger is None:
        connection.send_result(msg["id"], {"events": []})
        return
    since_ms = int(msg["since_ms"])
    limit = int(msg.get("limit", 40))
    events = await hass.async_add_executor_job(ledger.while_you_were_out, since_ms, limit) if hasattr(hass, "async_add_executor_job") else ledger.while_you_were_out(since_ms, limit)
    connection.send_result(msg["id"], {"events": events})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/run_energy_mpc",
        vol.Required("config"): dict,
    }
)
@websocket_api.async_response
async def ws_run_energy_mpc(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    from .energy_arbiter import plan_energy_mpc_48step
    cfg = msg.get("config") if isinstance(msg.get("config"), dict) else {}
    res = await hass.async_add_executor_job(plan_energy_mpc_48step, cfg) if hasattr(hass, "async_add_executor_job") else plan_energy_mpc_48step(cfg)
    connection.send_result(msg["id"], res)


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
async def ws_alert_start(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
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
    {
        vol.Required("type"): "house_control/alert_answer",
        vol.Required("call_id"): str,
        vol.Optional("device_id", default=""): str,
    }
)
@websocket_api.async_response
async def ws_alert_answer(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    did = str(msg.get("device_id") or _user_id(connection) or "device")[:80]
    try:
        call = await mgr.async_answer(str(msg["call_id"]), did, _display_name_for_conn(connection, did))
    except ValueError as err:
        connection.send_error(msg["id"], "call_error", str(err))
        return
    connection.send_result(msg["id"], {"call": call})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/alert_decline",
        vol.Required("call_id"): str,
        vol.Optional("device_id", default=""): str,
    }
)
@websocket_api.async_response
async def ws_alert_decline(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    did = str(msg.get("device_id") or _user_id(connection) or "device")[:80]
    try:
        call = await mgr.async_decline(str(msg["call_id"]), did, _display_name_for_conn(connection, did))
    except ValueError as err:
        connection.send_error(msg["id"], "call_error", str(err))
        return
    connection.send_result(msg["id"], {"call": call})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/alert_hangup",
        vol.Required("call_id"): str,
        vol.Optional("device_id", default=""): str,
    }
)
@websocket_api.async_response
async def ws_alert_hangup(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    did = str(msg.get("device_id") or _user_id(connection) or "device")[:80]
    try:
        call = await mgr.async_hangup(str(msg["call_id"]), did)
    except ValueError as err:
        connection.send_error(msg["id"], "call_error", str(err))
        return
    connection.send_result(msg["id"], {"call": call})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/alert_cancel",
        vol.Optional("call_id"): str,
        vol.Optional("preset"): str,
    }
)
@websocket_api.async_response
async def ws_alert_cancel(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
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
async def ws_alert_run_action(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    did = str(msg.get("device_id") or _user_id(connection) or "device")[:80]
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
    except PermissionError as err:
        connection.send_error(msg["id"], "unauthorized", str(err))
        return
    except ValueError as err:
        connection.send_error(msg["id"], "call_error", str(err))
        return
    connection.send_result(msg["id"], {"call": call})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/alert_list",
        vol.Optional("limit", default=20): int,
    }
)
@callback
def ws_alert_list(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    calls = mgr.list_calls(int(msg.get("limit", 20))) if mgr else []
    diag = runtime["state"].data.get("alert_diagnostics") or {"trace_latency": False, "recent_traces": []}
    result: dict[str, Any] = {"calls": calls, "trace_latency": bool(diag.get("trace_latency", False))}
    if _is_admin(connection):
        result["recent_traces"] = list(diag.get("recent_traces") or [])
    connection.send_result(msg["id"], result)


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/alert_set_diagnostics",
        vol.Required("trace_latency"): bool,
    }
)
@websocket_api.async_response
async def ws_alert_set_diagnostics(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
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
    diag = mgr.set_trace_enabled(bool(msg["trace_latency"]))
    await runtime["save"]()
    connection.send_result(msg["id"], diag)


@websocket_api.websocket_command({vol.Required("type"): "house_control/time"})
@callback
def ws_time(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    from .alert_calls import now_ms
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
async def ws_alert_report_timing(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    mgr = runtime.get("alert_manager")
    if mgr is None:
        connection.send_error(msg["id"], "unavailable", "Alert manager unavailable")
        return
    did = str(msg.get("device_id") or _user_id(connection) or "device")[:80]
    summary = mgr.record_latency_report(str(msg["call_id"]), did, dict(msg.get("report") or {}))
    if summary is not None:
        await runtime["save"]()
    connection.send_result(msg["id"], {"summary": summary})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/pairing_create",
        vol.Required("user_id"): str,
        vol.Required("base_url"): str,
    }
)
@callback
def ws_pairing_create(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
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
    }
)
@websocket_api.async_response
async def ws_pairing_register_device(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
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
        )
    except PermissionError as err:
        connection.send_error(msg["id"], "unauthorized", str(err))
        return
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    connection.send_result(msg["id"], {"device": dev})


@websocket_api.websocket_command({vol.Required("type"): "house_control/pairing_list_devices"})
@callback
def ws_pairing_list_devices(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    pm = runtime.get("pairing_manager")
    connection.send_result(msg["id"], {"devices": pm.list_devices() if pm else []})


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/pairing_revoke_device",
        vol.Required("device_id"): str,
    }
)
@websocket_api.async_response
async def ws_pairing_revoke_device(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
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
        try:
            body = await request.json()
        except Exception:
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
    """Authenticated snapshot endpoint serving async camera stills for active alert calls."""

    requires_auth = True
    url = "/api/house_control/alert_image/{call_id}"
    name = "api:house_control:alert_image"

    async def get(self, request: Any, call_id: str) -> Any:
        from aiohttp import web
        hass = request.app["hass"]
        runtime = hass.data.get(DOMAIN)
        mgr = runtime.get("alert_manager") if runtime else None
        if mgr is None:
            return web.Response(status=503)
        item = mgr.get_image(str(call_id).strip())
        if item is None:
            return web.Response(status=404)
        content_type, data = item
        return web.Response(body=data, content_type=content_type or "image/jpeg", headers={"Cache-Control": "no-store"})
