"""Coordinated full-screen alert calls, HLS stream pre-warming, and latency diagnostics."""

from __future__ import annotations

import asyncio
from collections import deque
import logging
import secrets
import time
from typing import Any, Awaitable, Callable

from homeassistant.core import HomeAssistant

from .alert_presets import (  # noqa: F401 - re-exported for backward compatibility
    ALERT_PRESETS,
    BLOCKED_ACTION_DOMAINS,
    DOMAIN_SUBVIEW_MAP,
    PHONE_MARKS,
    apply_latency_report,
    now_ms,
    sanitize_actions,
    summarize_latency_trace,
)
from .push_security import (  # noqa: F401 - re-exported for backward compatibility
    async_is_safe_push_endpoint,
    encrypt_unified_push_envelope,
    is_safe_push_endpoint,
)

_LOGGER = logging.getLogger(__name__)

MAX_CALL_HISTORY = 60
MAX_STORED_IMAGES = 24
MAX_LATENCY_TRACES = 30
DEFAULT_RING_TIMEOUT_SEC = 30
DEFAULT_ESCALATION_TIMEOUT_SEC = 25
DEFAULT_COOLDOWN_SEC = 10


async def async_prepare_hls_stream(hass: HomeAssistant, entity_id: str, idle_timeout: int) -> bool:
    """Warm an HA HLS camera stream in parallel with pushing the alert."""
    eid = (entity_id or "").strip()
    if not eid.startswith("camera."):
        return False
    try:
        from homeassistant.components.camera import CameraEntityFeature, get_camera_from_entity_id

        camera = get_camera_from_entity_id(hass, eid)
        if not (int(getattr(camera, "supported_features", 0)) & int(CameraEntityFeature.STREAM)):
            return False
        stream = await camera.async_create_stream()
        if stream is None:
            return False
        stream.add_provider("hls", timeout=max(30, int(idle_timeout)))
        await stream.start()
        return True
    except Exception as err:
        _LOGGER.warning("HLS pre-warm skipped for %s: %s", eid, err)
        return False


class AlertCallManager:
    """Tracks coordinated alert calls, escalations, snapshots, HLS warmups, and traces."""

    def __init__(
        self,
        hass: HomeAssistant,
        state: Any,
        notify: Callable[[list[str]], None],
        save: Callable[[], Awaitable[None]],
        ledger: Any = None,
        push_sender: Callable[[dict[str, Any], dict[str, Any]], Awaitable[bool]] | None = None,
        is_user_allowed_fn: Callable[..., tuple[bool, str]] | None = None,
        resolve_area_fn: Callable[[HomeAssistant, str], str | None] | None = None,
        lock: asyncio.Lock | None = None,
    ) -> None:
        self._hass = hass
        self._state = state
        self._notify = notify
        self._save = save
        self._ledger = ledger
        self._push_sender = push_sender
        self._is_user_allowed_fn = is_user_allowed_fn
        self._resolve_area_fn = resolve_area_fn
        self._lock = lock if lock is not None else asyncio.Lock()
        self._calls: dict[str, dict[str, Any]] = {}
        self._history: deque[str] = deque(maxlen=MAX_CALL_HISTORY)
        self._images: dict[str, tuple[str, bytes]] = {}
        self._image_order: deque[str] = deque(maxlen=MAX_STORED_IMAGES)
        self._last_start_mono: dict[str, float] = {}
        self._traces: dict[str, dict[str, Any]] = {}
        self._tasks: dict[str, asyncio.Task[Any]] = {}

    def stop(self) -> None:
        for task in list(self._tasks.values()):
            task.cancel()
        self._tasks.clear()

    def get_image(self, call_id: str) -> tuple[str, bytes] | None:
        return self._images.get(call_id)

    def get_call_camera(self, call_id: str) -> str:
        return str((self._calls.get(call_id) or {}).get("camera_entity") or "")

    def list_calls(self, limit: int = 20) -> list[dict[str, Any]]:
        ids = list(reversed(self._history))[: max(1, min(limit, MAX_CALL_HISTORY))]
        return [self._public_call(self._calls[cid]) for cid in ids if cid in self._calls]

    @staticmethod
    def _public_call(call: dict[str, Any]) -> dict[str, Any]:
        return {
            "call_id": call["call_id"],
            "preset": call["preset"],
            "state": call["state"],
            "title": call["title"],
            "body": call["body"],
            "camera_entity": call.get("camera_entity", ""),
            "snapshot_url": call.get("snapshot_url", ""),
            "single_screen": bool(call.get("single_screen", False)),
            "broadcast": bool(call.get("broadcast", False)),
            "audio_output": call.get("audio_output", "speaker"),
            "answered_by": call.get("answered_by", ""),
            "answered_by_name": call.get("answered_by_name", ""),
            "escalated": bool(call.get("escalated", False)),
            "device_ids": sorted(call.get("device_ids") or []),
            "declined_by": sorted(call.get("declined_by") or []),
            "feedback": dict(call.get("feedback") or {}),
            "active_entities": list(call.get("active_entities") or []),
            "actions": [{k: v for k, v in a.items() if k != "data"} for a in (call.get("actions") or [])],
            "started_at_ms": int(call.get("started_at_ms", 0)),
            "ended_at_ms": int(call.get("ended_at_ms", 0)),
            "trace": bool(call.get("trace", False)),
        }

    def _sync_state(self) -> None:
        recent = self.list_calls(limit=12)
        active = [c for c in recent if c["state"] in ("ringing", "answered")]
        diag = self._state.data.setdefault("alert_diagnostics", {"trace_latency": False, "recent_traces": []})
        self._state.data["alert_calls"] = {
            "active": active,
            "recent": recent,
            "updated_at_ms": now_ms(),
            "trace_latency": bool(diag.get("trace_latency", False)),
        }
        self._notify(["alert_calls"])

    def _log_event(self, kind: str, actor: str, entity_id: str, status: str, detail: dict[str, Any]) -> None:
        if self._ledger is None:
            return
        try:
            self._ledger.append(kind=kind, actor=actor, entity_id=entity_id, status=status, detail=detail)
        except Exception:
            pass

    def _collect_active_entities(self, entity_ids: list[str] | None, target_state: str = "on") -> list[dict[str, str]]:
        out: list[dict[str, str]] = []
        for eid in (entity_ids or [])[:16]:
            st = self._hass.states.get(str(eid))
            if st is not None and (not target_state or st.state == target_state):
                out.append({"entity_id": str(eid), "name": str(getattr(st, "name", eid)), "state": str(st.state)})
        return out

    def _resolve_devices(self, requested_ids: list[str] | None) -> list[dict[str, Any]]:
        paired = self._state.data.get("paired_devices") or {}
        if requested_ids:
            req = {str(x) for x in requested_ids}
            return [dict(v) for k, v in paired.items() if k in req and isinstance(v, dict)]
        return [dict(v) for v in paired.values() if isinstance(v, dict)]

    async def _dispatch_push(self, call: dict[str, Any], targets: list[dict[str, Any]], envelope: dict[str, Any]) -> None:
        if not targets:
            return
        trace = self._traces.get(call["call_id"])
        for dev in targets:
            did = str(dev.get("device_id") or "")
            sent_ms = now_ms()
            ok = False
            if self._push_sender is not None:
                try:
                    ok = await self._push_sender(dev, envelope)
                except Exception as err:
                    _LOGGER.warning("Push dispatch failed for %s: %s", did, err)
            done_ms = now_ms()
            if trace is not None and did:
                t_dev = trace.setdefault("devices", {}).setdefault(did, {})
                t_dev["push_sent_at_ms"] = sent_ms
                t_dev["push_done_at_ms"] = done_ms
                t_dev["push_ok"] = ok

    async def _collect_snapshot_bg(self, call_id: str, camera_entity: str) -> None:
        if not camera_entity.startswith("camera."):
            return
        try:
            from homeassistant.components.camera import async_get_image

            image = await async_get_image(self._hass, camera_entity)
            async with self._lock:
                call = self._calls.get(call_id)
                if call is None:
                    return
                if len(self._image_order) >= MAX_STORED_IMAGES:
                    self._images.pop(self._image_order.popleft(), None)
                self._image_order.append(call_id)
                self._images[call_id] = (str(image.content_type), bytes(image.content))
                call["snapshot_url"] = f"/api/house_control/alert_image/{call_id}"
                self._sync_state()
        except Exception as err:
            _LOGGER.warning("Alert snapshot failed for %s: %s", camera_entity, err)

    async def async_start_call(
        self,
        *,
        preset: str = "doorbell",
        title: str | None = None,
        body: str | None = None,
        camera_entity: str = "",
        single_screen: bool | None = None,
        broadcast: bool | None = None,
        audio_output: str | None = None,
        target_device_ids: list[str] | None = None,
        escalation_device_ids: list[str] | None = None,
        timeout_sec: int = DEFAULT_RING_TIMEOUT_SEC,
        escalation_timeout_sec: int = DEFAULT_ESCALATION_TIMEOUT_SEC,
        cooldown_sec: int = DEFAULT_COOLDOWN_SEC,
        active_entity_ids: list[str] | None = None,
        actions: list[dict[str, Any]] | None = None,
        is_test: bool = False,
        triggered_at_ms: int | None = None,
    ) -> dict[str, Any] | None:
        base = ALERT_PRESETS.get((preset or "doorbell").strip().lower(), ALERT_PRESETS["doorbell"])
        async with self._lock:
            now_m = time.monotonic()
            if not is_test:
                if (now_m - self._last_start_mono.get(base["id"], -float(cooldown_sec))) < max(0, cooldown_sec):
                    return None
                self._last_start_mono[base["id"]] = now_m
            call_id = secrets.token_hex(8)
            started_ms = now_ms()
            targets = self._resolve_devices(target_device_ids)
            diag = self._state.data.setdefault("alert_diagnostics", {"trace_latency": False, "recent_traces": []})
            trace_on = bool(diag.get("trace_latency", False))
            if trace_on:
                self._traces[call_id] = {
                    "call_id": call_id,
                    "trigger_at_ms": int(triggered_at_ms if triggered_at_ms is not None else started_ms),
                    "devices": {},
                }
            call: dict[str, Any] = {
                "call_id": call_id,
                "preset": base["id"],
                "state": "ringing",
                "title": (title or base["title"]).strip()[:80],
                "body": (body or base["body"]).strip()[:200],
                "camera_entity": (camera_entity or "").strip()[:160],
                "snapshot_url": "",
                "single_screen": bool(base["single_screen"] if single_screen is None else single_screen),
                "broadcast": bool(base["broadcast"] if broadcast is None else broadcast),
                "audio_output": "earpiece" if (audio_output or base["audio_output"]) == "earpiece" else "speaker",
                "answered_by": "",
                "answered_by_name": "",
                "escalated": False,
                "device_ids": {str(d.get("device_id")) for d in targets if d.get("device_id")},
                "escalation_device_ids": [str(x) for x in (escalation_device_ids or []) if x],
                "declined_by": set(),
                "viewing": set(),
                "feedback": {},
                "active_entities": self._collect_active_entities(active_entity_ids),
                "actions": sanitize_actions(actions, base["id"]),
                "started_at_ms": started_ms,
                "ended_at_ms": 0,
                "trace": trace_on,
            }
            self._calls[call_id] = call
            self._history.append(call_id)
            pub = self._public_call(call)
            self._sync_state()

        self._hass.bus.async_fire("house_control_alert_started", pub)
        self._log_event("alert_call", "ha_brain", call["camera_entity"] or call["preset"], "ringing", {"call_id": call_id, "preset": call["preset"]})
        if call["camera_entity"]:
            warm_timeout = max(30, int(timeout_sec) + int(escalation_timeout_sec))
            self._schedule_bg(async_prepare_hls_stream(self._hass, call["camera_entity"], warm_timeout))
            self._schedule_bg(self._collect_snapshot_bg(call_id, call["camera_entity"]))
        envelope = {
            "type": "alert_call",
            "call_id": call_id,
            "preset": call["preset"],
            "title": call["title"],
            "body": call["body"],
            "camera_id": call["camera_entity"],
            "single_screen": call["single_screen"],
            "broadcast": call["broadcast"],
            "trace": trace_on,
            "escalation": False,
        }
        await self._dispatch_push(call, targets, envelope)
        if not is_test and timeout_sec > 0:
            self._schedule_timeout(call_id, timeout_sec, escalation_timeout_sec)
        return pub

    def _schedule_bg(self, coro: Awaitable[Any]) -> None:
        if hasattr(self._hass, "async_create_task"):
            self._hass.async_create_task(coro)
        else:
            asyncio.create_task(coro)

    def _cancel_timeout(self, call_id: str) -> None:
        task = self._tasks.pop(call_id, None)
        if task is not None:
            task.cancel()

    def _schedule_timeout(self, call_id: str, timeout_sec: int, esc_timeout_sec: int) -> None:
        self._cancel_timeout(call_id)

        async def _runner() -> None:
            try:
                await asyncio.sleep(max(1, int(timeout_sec)))
                esc_targets: list[dict[str, Any]] = []
                esc_env: dict[str, Any] | None = None
                call_ref: dict[str, Any] | None = None
                async with self._lock:
                    call = self._calls.get(call_id)
                    if not call or call["state"] != "ringing":
                        return
                    esc_ids = [d for d in call.get("escalation_device_ids") or [] if d not in call["device_ids"]]
                    if esc_ids and not call["escalated"]:
                        esc_targets = self._resolve_devices(esc_ids)
                        if esc_targets:
                            call["escalated"] = True
                            call["device_ids"].update(str(d.get("device_id")) for d in esc_targets if d.get("device_id"))
                            call_ref = call
                            esc_env = {
                                "type": "alert_call", "call_id": call_id, "preset": call["preset"],
                                "title": call["title"], "body": call["body"], "camera_id": call["camera_entity"],
                                "single_screen": call["single_screen"], "broadcast": call["broadcast"],
                                "trace": bool(call["trace"]), "escalation": True,
                            }
                            self._sync_state()
                if esc_targets and call_ref and esc_env:
                    await self._dispatch_push(call_ref, esc_targets, esc_env)
                    await asyncio.sleep(max(1, int(esc_timeout_sec)))
                call_end = self._calls.get(call_id)
                if call_end and call_end["state"] == "ringing":
                    await self._finish_call(call_end, "missed", exclude_device_id=None)
            except asyncio.CancelledError:
                return

        self._tasks[call_id] = asyncio.create_task(_runner())

    async def async_answer(self, call_id: str, device_id: str, answerer_name: str) -> dict[str, Any]:
        async with self._lock:
            call = self._calls.get(call_id)
            if call is None:
                raise ValueError("Unknown alert call")
            is_single = bool(call.get("single_screen"))
            if is_single and call["state"] in ("ringing", "answered") and device_id not in call["feedback"]:
                call["viewing"].add(device_id)
                call["feedback"][device_id] = {"name": answerer_name, "feedback": "confirmed", "at_ms": now_ms()}
            if call["state"] == "answered":
                pub = self._public_call(call)
                self._sync_state()
                return pub
            if call["state"] != "ringing":
                raise ValueError("Alert call is no longer ringing")
            call["state"] = "answered"
            call["answered_by"] = device_id
            call["answered_by_name"] = answerer_name or device_id
            if not (is_single and call.get("broadcast")):
                self._cancel_timeout(call_id)
            pub = self._public_call(call)
            other_ids = [did for did in call["device_ids"] if did != device_id and did not in call["declined_by"]]
            push_targets = self._resolve_devices(other_ids)
            push_env = {
                "type": "alert_cancelled", "call_id": call_id, "preset": call["preset"],
                "state": "answered", "answered_by_name": call["answered_by_name"],
                "broadcast": bool(call.get("broadcast", False)),
            }
            self._sync_state()
        self._log_event("alert_call", answerer_name or device_id, call_id, "answered", {"preset": call["preset"]})
        await self._dispatch_push(call, push_targets, push_env)
        return pub

    async def async_decline(self, call_id: str, device_id: str, name: str = "") -> dict[str, Any]:
        finish_reason: str | None = None
        async with self._lock:
            call = self._calls.get(call_id)
            if call is None:
                raise ValueError("Unknown alert call")
            if call["state"] not in ("ringing", "answered"):
                return self._public_call(call)
            call["declined_by"].add(device_id)
            if call.get("single_screen"):
                call["feedback"].setdefault(device_id, {"name": name or device_id, "feedback": "declined", "at_ms": now_ms()})
                if call["state"] == "answered" and call.get("broadcast"):
                    if set(call["feedback"].keys()) >= call["device_ids"] and not call["viewing"]:
                        finish_reason = "ended"
            if finish_reason is None and call["state"] == "ringing" and call["device_ids"] and call["declined_by"] >= call["device_ids"]:
                finish_reason = "declined"
            if finish_reason is None:
                pub = self._public_call(call)
                self._sync_state()
                return pub
        await self._finish_call(call, finish_reason, exclude_device_id=None)
        return self._public_call(call)

    async def async_hangup(self, call_id: str, device_id: str) -> dict[str, Any]:
        exclude: str | None = device_id
        send_push = True
        async with self._lock:
            call = self._calls.get(call_id)
            if call is None:
                raise ValueError("Unknown alert call")
            if call["state"] not in ("ringing", "answered"):
                return self._public_call(call)
            if call["state"] == "answered" and call.get("single_screen"):
                call["viewing"].discard(device_id)
                if call.get("broadcast"):
                    if not (set(call["feedback"].keys()) >= call["device_ids"] and not call["viewing"]):
                        pub = self._public_call(call)
                        self._sync_state()
                        return pub
                    exclude = None
                else:
                    send_push = False
        await self._finish_call(call, "ended", exclude_device_id=exclude, push=send_push)
        return self._public_call(call)

    async def async_cancel_call(self, call_id: str | None = None, preset: str | None = None) -> int:
        targets = [
            c for c in list(self._calls.values())
            if c["state"] in ("ringing", "answered")
            and (not call_id or c["call_id"] == call_id)
            and (not preset or c["preset"] == preset)
        ]
        for call in targets:
            await self._finish_call(call, "cancelled", exclude_device_id=None)
        return len(targets)

    async def async_run_action(
        self,
        call_id: str,
        device_id: str,
        action_id: str,
        user_id: str,
        is_admin: bool,
        code: str | None = None,
        answerer_name: str = "",
    ) -> dict[str, Any]:
        call = self._calls.get(call_id)
        if call is None or call["state"] not in ("ringing", "answered"):
            raise ValueError("Alert call is not active")
        action = next((a for a in call.get("actions") or [] if a["id"] == action_id), None)
        if action is None:
            raise ValueError("Unknown alert action")
        kind = action["kind"]
        if kind == "perform":
            domain, service = action["domain"], action["service"]
            if domain in BLOCKED_ACTION_DOMAINS:
                raise PermissionError("Disallowed action domain")
            eid = action.get("entity_id")
            if not is_admin and not eid:
                raise PermissionError("Entity required for non-admin alert actions")
            if self._is_user_allowed_fn is not None:
                area_id = self._resolve_area_fn(self._hass, eid) if (eid and self._resolve_area_fn) else None
                ok, reason = self._is_user_allowed_fn(self._state.data, user_id, is_admin, area_id=area_id, entity_id=eid, sub_view=DOMAIN_SUBVIEW_MAP.get(domain))
                if not ok:
                    raise PermissionError(reason)
            data = dict(action.get("data") or {})
            if eid:
                data["entity_id"] = eid
            if code and action.get("requires_code"):
                data["code"] = code
            await self._hass.services.async_call(domain, service, data, blocking=False)
        elif kind == "script":
            sid = action["script_id"]
            if self._is_user_allowed_fn is not None:
                ok, reason = self._is_user_allowed_fn(self._state.data, user_id, is_admin, entity_id=sid, sub_view="flows")
                if not ok:
                    raise PermissionError(reason)
            vars_payload: dict[str, Any] = {"call_id": call_id, "preset": call["preset"]}
            if code and action.get("requires_code"):
                vars_payload["code"] = code
            await self._hass.services.async_call("script", "turn_on", {"entity_id": sid, "variables": vars_payload}, blocking=False)
        elif kind == "acknowledge":
            await self.async_answer(call_id, device_id, answerer_name or device_id)
        elif kind != "hangup":
            raise ValueError("Client-side action")

        self._log_event("alert_action", answerer_name or user_id, action_id, "ok", {"call_id": call_id})
        if kind == "hangup" or action.get("close_after"):
            await self._finish_call(call, "ended", exclude_device_id=device_id)
        return self._public_call(call)

    async def _finish_call(self, call: dict[str, Any], final_state: str, exclude_device_id: str | None, push: bool = True) -> None:
        push_targets: list[dict[str, Any]] = []
        async with self._lock:
            self._cancel_timeout(call["call_id"])
            call["state"] = final_state
            call["ended_at_ms"] = now_ms()
            if push:
                push_targets = self._resolve_devices([d for d in call["device_ids"] if d != exclude_device_id and d not in call["declined_by"]])
            self._sync_state()
        self._log_event("alert_call", "ha_brain", call["call_id"], final_state, {"preset": call["preset"]})
        if push and push_targets:
            await self._dispatch_push(
                call,
                push_targets,
                {"type": "alert_cancelled", "call_id": call["call_id"], "preset": call["preset"], "state": final_state, "answered_by_name": call.get("answered_by_name", ""), "broadcast": False},
            )

    def record_latency_report(self, call_id: str, device_id: str, report: dict[str, Any]) -> dict[str, Any] | None:
        trace = self._traces.get(call_id)
        if trace is None:
            return None
        summary = apply_latency_report(trace, device_id, report)
        diag = self._state.data.setdefault("alert_diagnostics", {"trace_latency": False, "recent_traces": []})
        recent = [r for r in (diag.get("recent_traces") or []) if not (r.get("call_id") == call_id and r.get("device_id") == device_id)]
        recent.insert(0, summary)
        diag["recent_traces"] = recent[:MAX_LATENCY_TRACES]
        self._sync_state()
        return summary

    def set_trace_enabled(self, enabled: bool) -> dict[str, Any]:
        diag = self._state.data.setdefault("alert_diagnostics", {"trace_latency": False, "recent_traces": []})
        diag["trace_latency"] = bool(enabled)
        self._sync_state()
        return dict(diag)
