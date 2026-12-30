"""Energy arbiter, load shedding, comfort profiles, event ledger, memory & MPC WS handlers."""

from __future__ import annotations

import time
from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant

from .alert_presets import DOMAIN_SUBVIEW_MAP
from .brain import is_valid_entity_id
from .state_tx import state_transaction
from .store import is_user_allowed
from .ws_common import _actor_name, _check_expected_version, _get_runtime, _is_admin, _resolve_entity_area_id, _user_id

_NON_ADMIN_RECEIPT_KINDS: frozenset[str] = frozenset({"receipt", "command", "sweep"})
_ADMIN_RECEIPT_KINDS: frozenset[str] = frozenset({"receipt", "command", "sweep", "mutation", "event"})
_RECEIPT_RATE_LIMIT = 30
_RECEIPT_WINDOW_SEC = 60.0
_INTERNAL_LEDGER_KINDS: frozenset[str] = frozenset({"mutation", "sentinel", "pairing", "alert_action"})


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
        async with state_transaction(runtime, immediate=True) as tx:
            if not _check_expected_version(runtime, connection, msg):
                return
            res = runtime["state"].configure_surplus_arbiter(msg["config"])
            tx.mark("surplus_arbiter")
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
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
        async with state_transaction(runtime, changed=["pv_health"]) as _tx:
            res = runtime["state"].record_pv_day(msg["day"])
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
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
    async with state_transaction(runtime, changed=["pv_health"], immediate=True) as _tx:
        res = runtime["state"].reset_pv_baseline(msg["reset_date_iso"])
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
        async with state_transaction(runtime, changed=["timed_commands"]) as _tx:
            entry = runtime["state"].arm_timed_command(raw_cmd, actor=_actor_name(connection))
    except (ValueError, TypeError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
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
    async with state_transaction(runtime) as tx:
        ok = runtime["state"].cancel_timed_command(eid)
        if ok:
            tx.mark("timed_commands")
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
        async with state_transaction(runtime, immediate=True) as tx:
            if not _check_expected_version(runtime, connection, msg):
                return
            res = runtime["state"].configure_load_shedding(msg["config"])
            tx.mark("load_shedding")
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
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
    async with state_transaction(runtime, immediate=True) as tx:
        if not _check_expected_version(runtime, connection, msg):
            return
        res = runtime["state"].configure_comfort_profiles(msg["profiles"])
        tx.mark("comfort_profiles")
    connection.send_result(msg["id"], {"comfort_profiles": res, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/set_active_comfort_profile", vol.Required("profile_id"): str})
@websocket_api.async_response
async def ws_set_active_comfort_profile(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
    async with state_transaction(runtime, changed=["comfort_profiles"]) as _tx:
        active = runtime["state"].set_active_comfort_profile(msg["profile_id"], actor)
    connection.send_result(msg["id"], {"active_comfort_profile": active, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/get_ledger", vol.Optional("limit", default=50): int, vol.Optional("kind"): str, vol.Optional("include_summary", default=True): bool}
)
@websocket_api.async_response
async def ws_get_ledger(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
        return ledger.query(limit=limit, kind=kind), (ledger.reliability_summary() if include_summary else None)

    events, summary = await hass.async_add_executor_job(_read) if hasattr(hass, "async_add_executor_job") else _read()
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
async def ws_record_receipt(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    kind = str(msg["kind"]).strip().lower()[:64]
    is_adm = _is_admin(connection)
    if kind not in (_ADMIN_RECEIPT_KINDS if is_adm else _NON_ADMIN_RECEIPT_KINDS):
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
        for k in [k for k, ts_list in rate_map.items() if not ts_list or (now_mono - ts_list[-1]) > _RECEIPT_WINDOW_SEC]:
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
        return ledger.append(kind=kind, actor=actor, entity_id=entity_id, status=status, latency_ms=latency_ms, detail=detail)

    row_id = await hass.async_add_executor_job(_write) if hasattr(hass, "async_add_executor_job") else _write()
    connection.send_result(msg["id"], {"ok": True, "id": row_id})


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/explain_entity", vol.Required("entity_id"): str, vol.Optional("limit", default=12): int}
)
@websocket_api.async_response
async def ws_explain_entity(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
    {vol.Required("type"): "house_control/search_memory", vol.Required("query"): str, vol.Optional("limit", default=30): int}
)
@websocket_api.async_response
async def ws_search_memory(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
    {vol.Required("type"): "house_control/while_you_were_out", vol.Required("since_ms"): int, vol.Optional("limit", default=40): int}
)
@websocket_api.async_response
async def ws_while_you_were_out(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    ledger = runtime.get("ledger")
    if ledger is None:
        connection.send_result(msg["id"], {"events": []})
        return
    since_ms = int(msg["since_ms"])
    limit = max(1, min(100, int(msg.get("limit", 40))))
    events = await hass.async_add_executor_job(ledger.while_you_were_out, since_ms, limit) if hasattr(hass, "async_add_executor_job") else ledger.while_you_were_out(since_ms, limit)
    if not _is_admin(connection):
        uid = _user_id(connection)
        filtered: list[dict[str, Any]] = []
        for ev in events:
            if not isinstance(ev, dict):
                continue
            kind = str(ev.get("kind") or "").strip().lower()
            if kind in _INTERNAL_LEDGER_KINDS:
                continue
            eid = str(ev.get("entity_id") or "").strip().lower()
            if not is_valid_entity_id(eid):
                continue
            dom = eid.split(".", 1)[0]
            ok, _reason = is_user_allowed(
                runtime["state"].data,
                uid,
                False,
                area_id=_resolve_entity_area_id(hass, eid),
                entity_id=eid,
                sub_view=DOMAIN_SUBVIEW_MAP.get(dom),
            )
            if ok:
                filtered.append(ev)
        events = filtered
    connection.send_result(msg["id"], {"events": events})


@websocket_api.websocket_command({vol.Required("type"): "house_control/run_energy_mpc", vol.Required("config"): dict})
@websocket_api.async_response
async def ws_run_energy_mpc(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    from .energy_arbiter import plan_energy_mpc_48step

    cfg = msg.get("config") if isinstance(msg.get("config"), dict) else {}
    res = await hass.async_add_executor_job(plan_energy_mpc_48step, cfg) if hasattr(hass, "async_add_executor_job") else plan_energy_mpc_48step(cfg)
    connection.send_result(msg["id"], res)
