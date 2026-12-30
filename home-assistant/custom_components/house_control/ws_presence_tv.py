"""Presence fusion and unified Room TV WebSocket handlers."""

from __future__ import annotations

import math
from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant

from .state_tx import state_transaction
from .store import is_user_allowed
from .ws_common import _actor_name, _check_expected_version, _get_runtime, _is_admin, _user_id


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/configure_presence", vol.Required("config"): dict}
)
@websocket_api.async_response
async def ws_configure_presence(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with state_transaction(runtime, changed=["presence_state"], immediate=True) as _tx:
            cfg = runtime["state"].configure_presence(msg["config"])
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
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
async def ws_record_presence_spot(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
        async with state_transaction(runtime, changed=["presence_state"]) as _tx:
            area = runtime["state"].record_presence_spot(str(msg["area_id"]).strip()[:80], clean_readings, spot_index=msg.get("spot_index"))
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    connection.send_result(msg["id"], {"area": area, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/ingest_ble_sightings", vol.Required("sightings"): list}
)
@websocket_api.async_response
async def ws_ingest_ble_sightings(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
        async with state_transaction(runtime, changed=["presence_state"]) as _tx:
            p_state, filtered = runtime["state"].ingest_ble_sightings(msg["sightings"], ha_states, own_entity_ids=own_ids)
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    connection.send_result(msg["id"], {"presence_state": p_state, "filtered_count": len(filtered), "version": runtime["state"].data["version"]})


@websocket_api.websocket_command(
    {vol.Required("type"): "house_control/configure_tv_rooms", vol.Required("config"): dict, vol.Optional("expected_version"): int}
)
@websocket_api.async_response
async def ws_configure_tv_rooms(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
            cfg = runtime["state"].configure_tv_rooms(msg["config"])
            tx.mark("tv_rooms")
    except (ValueError, TypeError, KeyError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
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
async def ws_tv_command(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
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
    allowed, reason = is_user_allowed(runtime["state"].data, _user_id(connection), _is_admin(connection), area_id=room.get("area_id"), sub_view="media")
    if not allowed:
        connection.send_error(msg["id"], "unauthorized", reason)
        return

    tv_mgr = runtime.get("tv_manager") or TvRoomManager(
        call_service=lambda d, s, data: hass.services.async_call(d, s, data, blocking=False),
        get_state=lambda eid: ((lambda st: {"state": st.state, "attributes": dict(st.attributes)} if st else None)(hass.states.get(eid))),
    )

    if action == "sleep_timer":
        try:
            raw_mins = 30 if param is None else int(param)
        except (ValueError, TypeError, OverflowError):
            connection.send_error(msg["id"], "invalid_format", "Invalid sleep_timer minutes")
            return
        if raw_mins <= 0:
            async with state_transaction(runtime) as tx:
                cleared = runtime["state"].clear_tv_sleep_timer(rid)
                if cleared:
                    tx.mark("tv_sleep_timers")
            connection.send_result(msg["id"], {"ok": True, "cleared": cleared, "version": runtime["state"].data["version"]})
            return
        mins = max(1, min(240, raw_mins))
        async with state_transaction(runtime, changed=["tv_sleep_timers"]) as _tx:
            entry = runtime["state"].arm_tv_sleep_timer(rid, mins, actor=_actor_name(connection))
        connection.send_result(msg["id"], {"ok": True, "sleep_timer": entry, "version": runtime["state"].data["version"]})
        return

    if action == "clear_sleep_timer":
        async with state_transaction(runtime) as tx:
            cleared = runtime["state"].clear_tv_sleep_timer(rid)
            if cleared:
                tx.mark("tv_sleep_timers")
        connection.send_result(msg["id"], {"ok": True, "cleared": cleared, "version": runtime["state"].data["version"]})
        return

    if action == "key":
        connection.send_result(msg["id"], {"ok": await tv_mgr.send_key(room, str(param or "")), "action": "key"})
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
        cur_lvl = cur_st.attributes.get("volume_level") if cur_st else None
        if isinstance(cur_lvl, (int, float)) and not isinstance(cur_lvl, bool) and math.isfinite(float(cur_lvl)):
            clamped = await tv_mgr.set_volume_capped(room, float(cur_lvl) * 100.0 + delta)
            connection.send_result(msg["id"], {"ok": True, "clamped_volume_pct": clamped})
            return
        if audio_eid:
            await hass.services.async_call("media_player", "volume_up" if delta >= 0 else "volume_down", {"entity_id": audio_eid}, blocking=False)
        connection.send_result(msg["id"], {"ok": bool(audio_eid), "action": "volume_step"})
        return

    if action == "mute":
        audio_eid = str(room.get("audio_entity") or room.get("tv_entity") or room.get("streamer_media") or "").strip()
        muted_val = param.strip().lower() not in ("false", "0", "off", "no", "") if isinstance(param, str) else bool(param)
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
            await hass.services.async_call("media_player", "play_media", {"entity_id": media_eid, "media_content_id": digits, "media_content_type": "channel"}, blocking=False)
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
            connection.send_result(msg["id"], {"ok": await tv_mgr.wake_via_cec(room), "action": "cec_wake"})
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
                await hass.services.async_call("media_player", "play_media", {"entity_id": media_eid, "media_content_id": f"https://www.youtube.com/watch?v={bm['target']}", "media_content_type": "url"}, blocking=False)
            elif bm["kind"] == "app":
                await hass.services.async_call("media_player", "select_source", {"entity_id": media_eid, "source": bm["target"]}, blocking=False)
            else:
                await hass.services.async_call("media_player", "play_media", {"entity_id": media_eid, "media_content_id": bm["target"], "media_content_type": "channel"}, blocking=False)
        ha_states = {st.entity_id: {"state": st.state} for st in hass.states.async_all()}
        connection.send_result(msg["id"], {"ok": bool(media_eid), "bookmark": bm, "truth": tv_power_truth(room, ha_states)})
        return

    connection.send_error(msg["id"], "invalid_format", f"Unsupported tv_command action: {action!r}")
