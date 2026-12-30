"""Alert call presets, action sanitization, and NTP-anchored latency trace helpers."""

from __future__ import annotations

import copy
import time
from typing import Any

BLOCKED_ACTION_DOMAINS: frozenset[str] = frozenset(
    {
        "homeassistant",
        "shell_command",
        "python_script",
        "hassio",
        "supervisor",
        "pyscript",
        "rest_command",
        "command_line",
        "notify",
        "persistent_notification",
    }
)

DOMAIN_SUBVIEW_MAP: dict[str, str] = {
    "lock": "security",
    "camera": "security",
    "alarm_control_panel": "security",
    "siren": "security",
    "cover": "covers",
    "light": "lights",
    "climate": "climate",
    "media_player": "media",
    "remote": "media",
    "switch": "devices",
    "valve": "devices",
    "water_heater": "devices",
    "vacuum": "devices",
}

PHONE_MARKS: tuple[str, ...] = ("received", "notified", "opened", "screen", "loaded")

ALERT_PRESETS: dict[str, dict[str, Any]] = {
    "doorbell": {
        "id": "doorbell",
        "title": "Doorbell",
        "body": "Someone is at the front door",
        "single_screen": False,
        "broadcast": False,
        "audio_output": "speaker",
        "actions": [{"id": "hangup", "label": "Hang up", "kind": "hangup", "icon": "close", "close_after": True}],
    },
    "gate": {
        "id": "gate",
        "title": "Gate Entry",
        "body": "Visitor waiting at the gate",
        "single_screen": False,
        "broadcast": False,
        "audio_output": "speaker",
        "actions": [{"id": "hangup", "label": "Hang up", "kind": "hangup", "icon": "close", "close_after": True}],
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
        "actions": [{"id": "ack", "label": "Confirm", "kind": "acknowledge", "icon": "check", "close_after": False}],
    },
    "fire_gas": {
        "id": "fire_gas",
        "title": "Fire / Gas Hazard",
        "body": "Immediate safety check required",
        "single_screen": True,
        "broadcast": True,
        "audio_output": "speaker",
        "actions": [{"id": "ack", "label": "Confirm", "kind": "acknowledge", "icon": "check", "close_after": False}],
    },
    "parcel": {
        "id": "parcel",
        "title": "Delivery",
        "body": "Package detected at the entry",
        "single_screen": True,
        "broadcast": False,
        "audio_output": "speaker",
        "actions": [{"id": "ack", "label": "Got it", "kind": "acknowledge", "icon": "check", "close_after": True}],
    },
}


def now_ms() -> int:
    return int(time.time() * 1000)


def apply_latency_report(trace: dict[str, Any], device_id: str, report: dict[str, Any]) -> dict[str, Any]:
    """Anchor monotonic device marks onto HA's wall clock via NTP midpoint sync."""
    sync = report.get("sync") or {}
    sent = float(sync.get("sent", 0))
    received = max(float(sync.get("received", sent)), sent)
    server_time = float(sync.get("server_time", now_ms()))
    offset = server_time - ((sent + received) / 2.0)
    raw_marks = report.get("marks") or {}
    anchored_marks = {
        mark: float(raw_marks[mark]) + offset
        for mark in PHONE_MARKS
        if mark in raw_marks and raw_marks[mark] is not None
    }
    entry = trace.setdefault("devices", {}).setdefault(device_id, {})
    if "phone" not in entry:
        entry["phone"] = {
            "marks": anchored_marks,
            "sync_error_ms": (received - sent) / 2.0,
            "device": dict(report.get("device") or {}),
        }
    return summarize_latency_trace(trace, device_id)


def _span(start: float | None, end: float | None) -> int | None:
    return None if start is None or end is None else round(end - start)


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


def sanitize_actions(raw_actions: Any, preset_id: str) -> list[dict[str, Any]]:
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
