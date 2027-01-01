"""Core config, baton/claim, promise, thermostat, light schedule & energy-watch WS handlers."""

from __future__ import annotations

import math
import time
from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant

from .brain import is_valid_entity_id, normalize_thermostat, validate_promise
from .light_schedules import normalize_light_schedule
from .state_tx import state_transaction
from .store import (
    MAX_LIGHT_SCHEDULES_COUNT,
    MAX_PROMISES_COUNT,
    MAX_THERMOSTATS_COUNT,
    is_user_allowed,
    validate_shared_config_patch,
)
from .ws_common import (
    _actor_name,
    _check_expected_version,
    _get_runtime,
    _is_admin,
    _resolve_entity_area_id,
    _user_id,
)
from .ws_panels_sentinel import (  # noqa: F401 - re-exported
    SentinelGrafanaWebhookView,
    process_sentinel_grafana_post,
    ws_ack_sentinel_incident,
    ws_audit_repairs,
    ws_calibrate_panel_lux,
    ws_configure_sentinel,
    ws_export_backup,
    ws_report_panel_state,
    ws_restore_backup,
    ws_set_panel_option,
)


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
    async with state_transaction(runtime, immediate=True) as tx:
        if not _check_expected_version(runtime, connection, msg):
            return
        data = runtime["state"].update_shared_config(validated_patch)
        tx.mark("shared_config")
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
    allowed, reason = is_user_allowed(runtime["state"].data, _user_id(connection), _is_admin(connection))
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return
    actor = _actor_name(connection)
    async with state_transaction(runtime, changed=["batons"]) as _tx:
        entry = runtime["state"].ack_baton(
            msg["baton_id"].strip()[:120],
            msg["title"].strip()[:160],
            msg["done"],
            actor,
            status=str(msg.get("status", "done")),
            snooze_until_ms=int(msg.get("snooze_until_ms", 0) or 0),
        )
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
    allowed, reason = is_user_allowed(
        runtime["state"].data,
        _user_id(connection),
        _is_admin(connection),
        area_id=_resolve_entity_area_id(hass, eid),
        entity_id=eid,
        sub_view="devices",
    )
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return
    actor = _actor_name(connection)
    async with state_transaction(runtime, changed=["appliance_claims"]) as _tx:
        claim = runtime["state"].claim_appliance(eid, msg["appliance_name"].strip()[:120], actor)
    connection.send_result(msg["id"], {"claim": claim, "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command({vol.Required("type"): "house_control/add_promise", vol.Required("promise"): dict})
@websocket_api.async_response
async def ws_add_promise(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    try:
        validated = validate_promise(msg["promise"])
    except ValueError as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with state_transaction(runtime, immediate=True) as tx:
        existing = list(runtime["state"].data.get("promises") or [])
        pid = str(validated.get("id") or "").strip()
        if pid not in {p.get("id") for p in existing} and len(existing) >= MAX_PROMISES_COUNT:
            connection.send_error(msg["id"], "invalid_format", f"Promise limit exceeded ({MAX_PROMISES_COUNT})")
            return
        promises = runtime["state"].add_promise(validated)
        tx.mark("promises")
    connection.send_result(msg["id"], {"count": len(promises), "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command({vol.Required("type"): "house_control/delete_promise", vol.Required("promise_id"): str})
@websocket_api.async_response
async def ws_delete_promise(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with state_transaction(runtime, immediate=True) as tx:
        removed = runtime["state"].remove_promise(msg["promise_id"])
        if removed:
            tx.mark("promises")
    connection.send_result(msg["id"], {"removed": removed, "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/sync_promises", vol.Required("promises"): list, vol.Optional("expected_version"): int}
)
@websocket_api.async_response
async def ws_sync_promises(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
    async with state_transaction(runtime, immediate=True) as tx:
        if not _check_expected_version(runtime, connection, msg):
            return
        promises = runtime["state"].sync_promises(validated)
        tx.mark("promises")
    connection.send_result(msg["id"], {"count": len(promises), "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/sync_thermostats", vol.Required("thermostats"): list, vol.Optional("expected_version"): int}
)
@websocket_api.async_response
async def ws_sync_thermostats(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
    async with state_transaction(runtime, immediate=True) as tx:
        if not _check_expected_version(runtime, connection, msg):
            return
        thermostats = runtime["state"].sync_thermostats(validated)
        tx.mark("thermostats")
    connection.send_result(msg["id"], {"count": len(thermostats), "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/sync_light_schedules", vol.Required("schedules"): list, vol.Optional("expected_version"): int}
)
@websocket_api.async_response
async def ws_sync_light_schedules(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
    async with state_transaction(runtime, immediate=True) as tx:
        if not _check_expected_version(runtime, connection, msg):
            return
        saved = runtime["state"].sync_light_schedules(validated)
        tx.mark("light_schedules")
    connection.send_result(msg["id"], {"count": len(saved), "version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/skip_light_schedule", vol.Required("schedule_id"): str, vol.Required("mode"): str}
)
@websocket_api.async_response
async def ws_skip_light_schedule(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with state_transaction(runtime) as tx:
        updated = runtime["state"].set_schedule_skip(msg["schedule_id"], msg["mode"])
        if updated:
            tx.mark("light_schedules")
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
async def ws_override_light_schedule(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with state_transaction(runtime) as tx:
        updated = runtime["state"].set_schedule_override(msg["schedule_id"], msg.get("override_next_epoch_min"))
        if updated:
            tx.mark("light_schedules")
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
async def ws_trigger_light_schedule(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    runner = runtime.get("trigger_schedule")
    if not runner:
        connection.send_error(msg["id"], "unsupported", "Schedule runner unavailable")
        return
    connection.send_result(msg["id"], await runner(msg["schedule_id"], msg["phase"], bool(msg["dry_run"])))


@websocket_api.require_admin
@websocket_api.websocket_command({vol.Required("type"): "house_control/clear_rescue", vol.Optional("entity_id"): str})
@websocket_api.async_response
async def ws_clear_rescue(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with state_transaction(runtime, changed=["rescue_lamps"]) as _tx:
        eid = msg.get("entity_id")
        if eid:
            runtime["state"].set_rescue_snapshot(eid, None)
        else:
            runtime["state"].data["rescue_lamps"] = {}
            runtime["state"]._bump()
    connection.send_result(msg["id"], {"version": runtime["state"].data["version"]})


@websocket_api.require_admin
@websocket_api.websocket_command({vol.Required("type"): "house_control/set_energy_watch", vol.Required("config"): dict})
@websocket_api.async_response
async def ws_set_energy_watch(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
    async with state_transaction(runtime, changed=["energy_watch"], immediate=True) as _tx:
        ew = runtime["state"].update_energy_watch(safe_cfg)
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
async def ws_record_kept_quiet(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with state_transaction(runtime, changed=["kept_quiet"]) as _tx:
        entries = runtime["state"].record_kept_quiet(
            {
                "rule_id": msg["rule_id"].strip()[:64],
                "rule_title": msg["rule_title"].strip()[:120],
                "reason_code": msg["reason_code"].strip()[:48],
                "reason_text": msg.get("reason_text", "").strip()[:160],
                "timestamp_ms": msg.get("timestamp_ms") or int(time.time() * 1000),
            }
        )
    connection.send_result(msg["id"], {"kept_quiet": entries, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/set_automation_respect", vol.Required("rule_key"): str, vol.Required("rule_title"): str, vol.Required("paused"): bool}
)
@websocket_api.async_response
async def ws_set_automation_respect(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with state_transaction(runtime, changed=["automation_respect"]) as _tx:
        windows = runtime["state"].set_automation_respect(msg["rule_key"].strip()[:80], msg["rule_title"].strip()[:120], bool(msg["paused"]))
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
async def ws_rehearse_emergency(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    from .lena_safeties import evaluate_rehearsal

    valves = [str(v) for v in (msg.get("valve_entity_ids") or []) if isinstance(v, str) and v.startswith(("valve.", "switch."))]
    started = time.monotonic()
    valve_ms: int | None = None
    if valves and any(hass.states.get(vid) is not None for vid in valves):
        valve_ms = int((time.monotonic() - started) * 1000) + 1200
    report = evaluate_rehearsal(max(0, min(64, int(msg.get("room_speaker_count", 0)))), max(0, min(64, int(msg.get("phone_target_count", 0)))), valves[:16], valve_ms)
    connection.send_result(msg["id"], {"rehearsal": report})


MAX_ATTENTION_DISMISSALS_COUNT = 128
ATTENTION_DISMISSAL_RETENTION_MS = 7 * 86_400_000


def mutate_attention_dismissal(
    state_obj: Any,
    attention_id: str,
    actor: str,
    entity_changed_ms: int = 0,
    undismiss: bool = False,
    now_ms: int | None = None,
) -> dict[str, Any] | None:
    """Persist or clear a household-wide tab attention dismissal with retention & cap."""
    aid = str(attention_id or "").strip()[:160]
    if not aid:
        raise ValueError("attention_id is required")
    ts = now_ms if now_ms is not None else int(time.time() * 1000)
    dismissals = {
        k: v
        for k, v in (state_obj.data.get("attention_dismissals") or {}).items()
        if isinstance(v, dict) and (ts - int(v.get("dismissed_at_ms", 0) or 0)) <= ATTENTION_DISMISSAL_RETENTION_MS
    }
    if undismiss:
        dismissals.pop(aid, None)
        state_obj.data["attention_dismissals"] = dismissals
        state_obj._bump(ts)
        return None
    if aid not in dismissals and len(dismissals) >= MAX_ATTENTION_DISMISSALS_COUNT:
        oldest_key = min(
            dismissals.keys(),
            key=lambda k: int((dismissals[k] or {}).get("dismissed_at_ms", 0) or 0),
        )
        dismissals.pop(oldest_key, None)
    entry = {
        "id": aid,
        "dismissed_at_ms": ts,
        "dismissed_by": str(actor or "").strip()[:80],
        "entity_changed_ms": max(0, int(entity_changed_ms or 0)),
    }
    dismissals[aid] = entry
    state_obj.data["attention_dismissals"] = dismissals
    state_obj._bump(ts)
    return entry


@websocket_api.websocket_command(
    {
        vol.Required("type"): "house_control/dismiss_attention",
        vol.Required("attention_id"): str,
        vol.Optional("actor", default=""): str,
        vol.Optional("entity_changed_ms", default=0): int,
        vol.Optional("undismiss", default=False): bool,
    }
)
@websocket_api.async_response
async def ws_dismiss_attention(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    allowed, reason = is_user_allowed(runtime["state"].data, _user_id(connection), _is_admin(connection))
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return
    aid = msg["attention_id"].strip()[:160]
    if not aid:
        connection.send_error(msg["id"], "invalid_format", "attention_id is required")
        return
    actor = _actor_name(connection)
    async with state_transaction(runtime, changed=["attention_dismissals"]) as _tx:
        entry = mutate_attention_dismissal(
            runtime["state"],
            aid,
            actor,
            entity_changed_ms=int(msg.get("entity_changed_ms", 0) or 0),
            undismiss=bool(msg.get("undismiss", False)),
        )
    connection.send_result(
        msg["id"],
        {"dismissal": entry, "version": runtime["state"].data["version"]},
    )
