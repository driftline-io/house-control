"""Pure-Python clean-room Lena safety, prompt firewall & automation-respect logic."""

from __future__ import annotations

import re
import time
from typing import Any

RE_NAG_SCHEDULE_MS = (30_000, 120_000, 300_000, 900_000)
MANUAL_UNDO_BACKOFF_MS = 14 * 86_400_000
MAX_KEPT_QUIET_LOG = 40

_INJECTION_PATTERNS = (
    re.compile(r"(?i)ignore\s+(all\s+|previous\s+|prior\s+)*instructions?"),
    re.compile(r"(?i)</?\s*(system|tool_call|function_call|assistant|developer)[^>]*>"),
    re.compile(r"(?i)\b(call_service|homeassistant\.|shell_command|python_script|lock\.unlock)\b"),
)


def is_spark_safe_hazard(kind: str) -> bool:
    """Combustible gas leaks must NEVER toggle wall lights, switches, or relays."""
    return kind.strip().lower() == "gas"


def preserves_sprinkler_water(kind: str) -> bool:
    return kind.strip().lower() in {"fire", "smoke", "co", "carbon_monoxide", "gas"}


def resolve_ack_outcome(origin: str, force_quiet_rooms: bool = False) -> dict[str, Any]:
    if origin.strip().lower() == "phone_away" and not force_quiet_rooms:
        return {
            "silence_this_device": True,
            "silence_home_rooms": False,
            "silence_other_phones": False,
            "offer_quiet_rooms_button": True,
        }
    return {
        "silence_this_device": True,
        "silence_home_rooms": True,
        "silence_other_phones": True,
        "offer_quiet_rooms_button": False,
    }


def sanitize_untrusted_ha_text(raw: str, max_len: int = 160) -> str:
    cleaned = re.sub(r"[\r\n\t]+", " ", raw or "")
    cleaned = re.sub(r"[\x00-\x1f\x7f]", "", cleaned)
    for pat in _INJECTION_PATTERNS:
        cleaned = pat.sub("[filtered]", cleaned)
    return cleaned.strip()[:max_len]


def is_tool_execution_allowed(mode: str) -> bool:
    return mode.strip().lower() == "interactive_user_query"


def append_kept_quiet(existing: list[dict[str, Any]], entry: dict[str, Any]) -> list[dict[str, Any]]:
    now_ms = int(entry.get("timestamp_ms") or time.time() * 1000)
    clean_entry = {
        "id": str(entry.get("id") or f"kq_{now_ms}")[:64],
        "rule_id": str(entry.get("rule_id") or "")[:64],
        "rule_title": sanitize_untrusted_ha_text(str(entry.get("rule_title") or "Automation"), 80),
        "reason_code": str(entry.get("reason_code") or "quiet_hours")[:48],
        "reason_text": sanitize_untrusted_ha_text(str(entry.get("reason_text") or ""), 160),
        "timestamp_ms": now_ms,
    }
    combined = [clean_entry] + [dict(x) for x in existing]
    seen: set[tuple[str, str, int]] = set()
    deduped: list[dict[str, Any]] = []
    for item in combined:
        k = (str(item.get("rule_id")), str(item.get("reason_code")), int(item.get("timestamp_ms", 0)) // 60_000)
        if k in seen:
            continue
        seen.add(k)
        deduped.append(item)
        if len(deduped) >= MAX_KEPT_QUIET_LOG:
            break
    return deduped


def create_respect_window(rule_key: str, rule_title: str, now_ms: int | None = None) -> dict[str, Any]:
    ts = int(now_ms if now_ms is not None else time.time() * 1000)
    return {
        "rule_key": rule_key[:80],
        "rule_title": sanitize_untrusted_ha_text(rule_title, 80),
        "undone_at_ms": ts,
        "paused_until_ms": ts + MANUAL_UNDO_BACKOFF_MS,
    }


def is_respect_suppressed(window: dict[str, Any] | None, now_ms: int | None = None) -> bool:
    if not window:
        return False
    ts = int(now_ms if now_ms is not None else time.time() * 1000)
    return ts < int(window.get("paused_until_ms", 0))


def evaluate_rehearsal(
    room_speaker_count: int,
    phone_target_count: int,
    valve_ids: list[str],
    valve_response_ms: int | None,
    now_ms: int | None = None,
) -> dict[str, Any]:
    ts = int(now_ms if now_ms is not None else time.time() * 1000)
    has_targets = room_speaker_count > 0 or phone_target_count > 0
    valve_ok = (len(valve_ids) == 0) or (valve_response_ms is not None and 0 <= valve_response_ms <= 45_000)
    passed = has_targets and valve_ok
    if not has_targets:
        status = "NO_TARGETS"
    elif valve_ids and not valve_ok:
        status = "VALVE_TIMEOUT"
    elif not valve_ids:
        status = "PASS_NO_VALVE"
    else:
        status = "PASSED"
    return {
        "id": f"reh_{ts}",
        "passed": passed,
        "status": status,
        "room_speaker_count": int(room_speaker_count),
        "phone_target_count": int(phone_target_count),
        "valve_entity_ids": list(valve_ids),
        "valve_responded_within_45s": bool(valve_ids and valve_ok),
        "timestamp_ms": ts,
    }
