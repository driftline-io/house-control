"""Coordinated full-screen alert calls, HLS stream pre-warming, and latency diagnostics."""

from __future__ import annotations

import asyncio
from collections import deque
import copy
import ipaddress
import json
import logging
import secrets
import time
from typing import Any, Awaitable, Callable
from urllib.parse import urlparse

from homeassistant.core import HomeAssistant

_LOGGER = logging.getLogger(__name__)

MAX_CALL_HISTORY = 60
MAX_STORED_IMAGES = 24
MAX_LATENCY_TRACES = 30
DEFAULT_RING_TIMEOUT_SEC = 30
DEFAULT_ESCALATION_TIMEOUT_SEC = 25
DEFAULT_COOLDOWN_SEC = 10

BLOCKED_ACTION_DOMAINS: frozenset[str] = frozenset(
    {"homeassistant", "shell_command", "python_script", "hassio", "supervisor"}
)

PHONE_MARKS: tuple[str, ...] = ("received", "notified", "opened", "screen", "loaded")

ALERT_PRESETS: dict[str, dict[str, Any]] = {
    "doorbell": {
        "id": "doorbell",
        "title": "Doorbell",
        "body": "Someone is at the front door",
        "single_screen": False,
        "broadcast": False,
        "audio_output": "speaker",
        "actions": [
            {"id": "hangup", "label": "Hang up", "kind": "hangup", "icon": "close", "close_after": True},
        ],
    },
    "gate": {
        "id": "gate",
        "title": "Gate Entry",
        "body": "Visitor waiting at the gate",
        "single_screen": False,
        "broadcast": False,
        "audio_output": "speaker",
        "actions": [
            {"id": "hangup", "label": "Hang up", "kind": "hangup", "icon": "close", "close_after": True},
        ],
    },
    "intrusion": {
        "id": "intrusion",
        "title": "Intrusion Alert",
        "body": "Perimeter sensor triggered",
        "single_screen": False,
        "broadcast": True,
        "audio_output": "speaker",
        "actions": [
            {"id": "ack", "label": "I'm checking", "kind": "acknowledge", "icon": "check"},
            {"id": "hangup", "label": "Close", "kind": "hangup", "icon": "close", "close_after": True},
        ],
    },
    "water_leak": {
        "id": "water_leak",
        "title": "Water Leak",
        "body": "Moisture detected — shut off valve if needed",
        "single_screen": True,
        "broadcast": True,
        "audio_output": "speaker",
        "actions": [
            {"id": "ack", "label": "Confirm", "kind": "acknowledge", "icon": "check", "close_after": False},
        ],
    },
    "fire_gas": {
        "id": "fire_gas",
        "title": "Fire / Gas Hazard",
        "body": "Immediate safety check required",
        "single_screen": True,
        "broadcast": True,
        "audio_output": "speaker",
        "actions": [
            {"id": "ack", "label": "Confirm", "kind": "acknowledge", "icon": "check", "close_after": False},
        ],
    },
    "parcel": {
        "id": "parcel",
        "title": "Delivery",
        "body": "Package detected at the entry",
        "single_screen": True,
        "broadcast": False,
        "audio_output": "speaker",
        "actions": [
            {"id": "ack", "label": "Got it", "kind": "acknowledge", "icon": "check", "close_after": True},
        ],
    },
}


def is_safe_push_endpoint(raw_url: str) -> bool:
    """Allow HTTPS or strict RFC1918/local HTTP UnifiedPush endpoints only."""
    try:
        parsed = urlparse((raw_url or "").strip())
    except ValueError:
        return False
    if not parsed.hostname or parsed.username or parsed.password:
        return False
    if parsed.scheme == "https":
        return True
    if parsed.scheme != "http":
        return False
    host = parsed.hostname.lower().strip("[]")
    if host.endswith(".local") or host.endswith(".lan"):
        return True
    try:
        addr = ipaddress.ip_address(host)
        return isinstance(addr, ipaddress.IPv4Address) and (
            addr in ipaddress.ip_network("10.0.0.0/8")
            or addr in ipaddress.ip_network("172.16.0.0/12")
            or addr in ipaddress.ip_network("192.168.0.0/16")
        )
    except ValueError:
        return False


def now_ms() -> int:
    return int(time.time() * 1000)


def apply_latency_report(trace: dict[str, Any], device_id: str, report: dict[str, Any]) -> dict[str, Any]:
    """Anchor monotonic device marks onto HA's wall clock via NTP midpoint sync."""
    sync = report.get("sync") or {}
    sent = float(sync.get("sent", 0))
    received = max(float(sync.get("received", sent)), sent)
    server_time = float(sync.get("server_time", now_ms()))
    midpoint = (sent + received) / 2.0
    offset = server_time - midpoint
    raw_marks = report.get("marks") or {}
    anchored_marks: dict[str, float] = {}
    for mark in PHONE_MARKS:
        if mark in raw_marks and raw_marks[mark] is not None:
            anchored_marks[mark] = float(raw_marks[mark]) + offset
    entry = trace.setdefault("devices", {}).setdefault(device_id, {})
    if "phone" not in entry:
        entry["phone"] = {
            "marks": anchored_marks,
            "sync_error_ms": (received - sent) / 2.0,
            "device": dict(report.get("device") or {}),
        }
    return summarize_latency_trace(trace, device_id)


def _span(start: float | None, end: float | None) -> int | None:
    if start is None or end is None:
        return None
    return round(end - start)


def summarize_latency_trace(trace: dict[str, Any], device_id: str) -> dict[str, Any]:
    dev = (trace.get("devices") or {}).get(device_id) or {}
    phone = dev.get("phone") or {}
    marks = phone.get("marks") or {}
    trigger_at = trace.get("trigger_at_ms")
    sent = dev.get("push_sent_at_ms")
    done = dev.get("push_done_at_ms")
    return {
        "call_id": str(trace.get("call_id") or ""),
        "device_id": device_id,
        "total_ms": _span(trigger_at, marks.get("notified")),
        "ha_ms": _span(trigger_at, sent),
        "push_ms": _span(sent, done),
        "delivery_ms": _span(done, marks.get("received")),
        "phone_ms": _span(marks.get("received"), marks.get("notified")),
        "open_ms": _span(marks.get("notified"), marks.get("screen")),
        "load_ms": _span(marks.get("screen"), marks.get("loaded")),
        "sync_error_ms": round(float(phone["sync_error_ms"])) if "sync_error_ms" in phone else None,
        "device": dict(phone.get("device") or {}),
    }


async def async_prepare_hls_stream(hass: HomeAssistant, entity_id: str, idle_timeout: int) -> bool:
    """Warm an HA HLS camera stream in parallel with pushing the alert."""
    eid = (entity_id or "").strip()
    if not eid.startswith("camera."):
        return False
    try:
        from homeassistant.components.camera import (  # noqa: PLC0415
            CameraEntityFeature,
            get_camera_from_entity_id,
        )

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


def _sanitize_actions(raw_actions: Any, preset_id: str) -> list[dict[str, Any]]:
    if not isinstance(raw_actions, list) or not raw_actions:
        return copy.deepcopy(ALERT_PRESETS.get(preset_id, ALERT_PRESETS["doorbell"])["actions"])
    out: list[dict[str, Any]] = []
    for item in raw_actions[:6]:
        if not isinstance(item, dict):
            continue
        aid = str(item.get("id") or "").strip()[:48]
        label = str(item.get("label") or "").strip()[:48]
        kind = str(item.get("kind") or "").strip().lower()
        if not aid or not label or kind not in ("perform", "script", "acknowledge", "hangup", "tel", "url"):
            continue
        entry: dict[str, Any] = {
            "id": aid,
            "label": label,
            "kind": kind,
            "icon": str(item.get("icon") or "check")[:40],
            "requires_unlock": bool(item.get("requires_unlock", False)),
            "requires_code": bool(item.get("requires_code", False)),
            "close_after": bool(item.get("close_after", False)),
        }
        if kind == "perform":
            domain = str(item.get("domain") or "").strip().lower()
            service = str(item.get("service") or "").strip().lower()
            if not domain or not service or domain in BLOCKED_ACTION_DOMAINS:
                continue
            entry["domain"] = domain
            entry["service"] = service
            if item.get("entity_id"):
                entry["entity_id"] = str(item["entity_id"]).strip()[:160]
            if isinstance(item.get("data"), dict):
                entry["data"] = dict(item["data"])
        elif kind == "script":
            sid = str(item.get("script_id") or item.get("entity_id") or "").strip()
            if not sid:
                continue
            entry["script_id"] = sid if sid.startswith("script.") else f"script.{sid}"
        elif kind in ("tel", "url"):
            entry["target"] = str(item.get("target") or "").strip()[:256]
        out.append(entry)
    return out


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
    ) -> None:
        self._hass = hass
        self._state = state
        self._notify = notify
        self._save = save
        self._ledger = ledger
        self._push_sender = push_sender
        self._is_user_allowed_fn = is_user_allowed_fn
        self._resolve_area_fn = resolve_area_fn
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

    def list_calls(self, limit: int = 20) -> list[dict[str, Any]]:
        ids = list(reversed(self._history))[: max(1, min(limit, MAX_CALL_HISTORY))]
        return [self._public_call(self._calls[cid]) for cid in ids if cid in self._calls]

    def _public_call(self, call: dict[str, Any]) -> dict[str, Any]:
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
            "actions": [
                {k: v for k, v in a.items() if k not in ("data",)}
                for a in (call.get("actions") or [])
            ],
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
            from homeassistant.components.camera import async_get_image  # noqa: PLC0415

            image = await async_get_image(self._hass, camera_entity)
            call = self._calls.get(call_id)
            if call is None:
                return
            if len(self._image_order) >= MAX_STORED_IMAGES:
                oldest = self._image_order.popleft()
                self._images.pop(oldest, None)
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
        preset_key = (preset or "doorbell").strip().lower()
        base = ALERT_PRESETS.get(preset_key, ALERT_PRESETS["doorbell"])
        now_m = time.monotonic()
        if not is_test:
            last_m = self._last_start_mono.get(base["id"], -float(cooldown_sec))
            if (now_m - last_m) < max(0, cooldown_sec):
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
            "actions": _sanitize_actions(actions, base["id"]),
            "started_at_ms": started_ms,
            "ended_at_ms": 0,
            "trace": trace_on,
        }
        self._calls[call_id] = call
        self._history.append(call_id)
        self._sync_state()
        self._hass.bus.async_fire("house_control_alert_started", self._public_call(call))
        self._log_event("alert_call", "ha_brain", call["camera_entity"] or call["preset"], "ringing", {"call_id": call_id, "preset": call["preset"]})

        # #1 Parallel HLS pre-warm + #3 non-blocking background snapshot fetch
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
        return self._public_call(call)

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
                call = self._calls.get(call_id)
                if not call or call["state"] != "ringing":
                    return
                esc_ids = [d for d in call.get("escalation_device_ids") or [] if d not in call["device_ids"]]
                if esc_ids and not call["escalated"]:
                    esc_targets = self._resolve_devices(esc_ids)
                    if esc_targets:
                        call["escalated"] = True
                        call["device_ids"].update(str(d.get("device_id")) for d in esc_targets if d.get("device_id"))
                        self._sync_state()
                        await self._dispatch_push(
                            call,
                            esc_targets,
                            {
                                "type": "alert_call",
                                "call_id": call_id,
                                "preset": call["preset"],
                                "title": call["title"],
                                "body": call["body"],
                                "camera_id": call["camera_entity"],
                                "single_screen": call["single_screen"],
                                "broadcast": call["broadcast"],
                                "trace": bool(call["trace"]),
                                "escalation": True,
                            },
                        )
                        await asyncio.sleep(max(1, int(esc_timeout_sec)))
                call = self._calls.get(call_id)
                if call and call["state"] == "ringing":
                    await self._finish_call(call, "missed", exclude_device_id=None)
            except asyncio.CancelledError:
                return

        self._tasks[call_id] = asyncio.create_task(_runner())

    async def async_answer(self, call_id: str, device_id: str, answerer_name: str) -> dict[str, Any]:
        call = self._calls.get(call_id)
        if call is None:
            raise ValueError("Unknown alert call")
        # Atomic check-and-write with ZERO awaits between check and mutation so only first answerer wins.
        is_single = bool(call.get("single_screen"))
        if is_single and call["state"] in ("ringing", "answered") and device_id not in call["feedback"]:
            call["viewing"].add(device_id)
            call["feedback"][device_id] = {"name": answerer_name, "feedback": "confirmed", "at_ms": now_ms()}
        if call["state"] == "answered":
            self._sync_state()
            return self._public_call(call)
        if call["state"] != "ringing":
            raise ValueError("Alert call is no longer ringing")
        call["state"] = "answered"
        call["answered_by"] = device_id
        call["answered_by_name"] = answerer_name or device_id
        if not (is_single and call.get("broadcast")):
            self._cancel_timeout(call_id)
        self._sync_state()
        self._log_event("alert_call", answerer_name or device_id, call_id, "answered", {"preset": call["preset"]})
        other_ids = [did for did in call["device_ids"] if did != device_id and did not in call["declined_by"]]
        await self._dispatch_push(
            call,
            self._resolve_devices(other_ids),
            {
                "type": "alert_cancelled",
                "call_id": call_id,
                "preset": call["preset"],
                "state": "answered",
                "answered_by_name": call["answered_by_name"],
                "broadcast": bool(call.get("broadcast", False)),
            },
        )
        return self._public_call(call)

    async def async_decline(self, call_id: str, device_id: str, name: str = "") -> dict[str, Any]:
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
                    await self._finish_call(call, "ended", exclude_device_id=None)
                    return self._public_call(call)
        if call["state"] == "ringing" and call["device_ids"] and call["declined_by"] >= call["device_ids"]:
            await self._finish_call(call, "declined", exclude_device_id=None)
        else:
            self._sync_state()
        return self._public_call(call)

    async def async_hangup(self, call_id: str, device_id: str) -> dict[str, Any]:
        call = self._calls.get(call_id)
        if call is None:
            raise ValueError("Unknown alert call")
        if call["state"] not in ("ringing", "answered"):
            return self._public_call(call)
        if call["state"] == "answered" and call.get("single_screen"):
            call["viewing"].discard(device_id)
            if call.get("broadcast"):
                if set(call["feedback"].keys()) >= call["device_ids"] and not call["viewing"]:
                    await self._finish_call(call, "ended", exclude_device_id=None)
                else:
                    self._sync_state()
                return self._public_call(call)
            await self._finish_call(call, "ended", exclude_device_id=device_id, push=False)
            return self._public_call(call)
        await self._finish_call(call, "ended", exclude_device_id=device_id)
        return self._public_call(call)

    async def async_cancel_call(self, call_id: str | None = None, preset: str | None = None) -> int:
        cancelled = 0
        for call in list(self._calls.values()):
            if call["state"] not in ("ringing", "answered"):
                continue
            if call_id and call["call_id"] != call_id:
                continue
            if preset and call["preset"] != preset:
                continue
            await self._finish_call(call, "cancelled", exclude_device_id=None)
            cancelled += 1
        return cancelled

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
            domain = action["domain"]
            service = action["service"]
            if domain in BLOCKED_ACTION_DOMAINS:
                raise PermissionError("Disallowed action domain")
            eid = action.get("entity_id")
            if self._is_user_allowed_fn is not None:
                area_id = self._resolve_area_fn(self._hass, eid) if (eid and self._resolve_area_fn) else None
                ok, reason = self._is_user_allowed_fn(self._state.data, user_id, is_admin, area_id=area_id, entity_id=eid)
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
                ok, reason = self._is_user_allowed_fn(self._state.data, user_id, is_admin, entity_id=sid)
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

    async def _finish_call(
        self,
        call: dict[str, Any],
        final_state: str,
        exclude_device_id: str | None,
        push: bool = True,
    ) -> None:
        self._cancel_timeout(call["call_id"])
        call["state"] = final_state
        call["ended_at_ms"] = now_ms()
        self._sync_state()
        self._log_event("alert_call", "ha_brain", call["call_id"], final_state, {"preset": call["preset"]})
        if push:
            recipients = [d for d in call["device_ids"] if d != exclude_device_id and d not in call["declined_by"]]
            await self._dispatch_push(
                call,
                self._resolve_devices(recipients),
                {
                    "type": "alert_cancelled",
                    "call_id": call["call_id"],
                    "preset": call["preset"],
                    "state": final_state,
                    "answered_by_name": call.get("answered_by_name", ""),
                    "broadcast": False,
                },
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
