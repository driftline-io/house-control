"""Pure delta-event push hub for House Control WebSocket subscriptions."""

from __future__ import annotations

import copy
from typing import Any, Callable

from .store import sanitize_delta_for_user

TRACKED_SECTIONS = (
    "shared_config",
    "batons",
    "appliance_claims",
    "promises",
    "thermostats",
    "light_schedules",
    "rescue_lamps",
    "energy_watch",
    "kept_quiet",
    "automation_respect",
    "wall_panels",
    "sentinel_incidents",
    "presence_state",
    "tv_rooms",
    "tv_sleep_timers",
    "surplus_arbiter",
    "pv_health",
    "timed_commands",
    "load_shedding",
    "comfort_profiles",
    "alert_calls",
    "home_dossier",
    "floorplan_meta",
    "attention_dismissals",
)


def build_delta_event(state_data: dict[str, Any], changed: list[str]) -> dict[str, Any]:
    """Builds a compact versioned delta payload including changed state sections."""
    normalized_changed = [s for s in dict.fromkeys(changed) if s in TRACKED_SECTIONS]
    payload: dict[str, Any] = {
        "version": int(state_data.get("version", 0)),
        "updated_at_ms": int(state_data.get("updated_at_ms", 0)),
        "batons_updated_at_ms": int(state_data.get("batons_updated_at_ms", 0)),
        "claims_updated_at_ms": int(state_data.get("claims_updated_at_ms", 0)),
        "changed": normalized_changed,
    }
    for key in normalized_changed:
        if key in state_data:
            payload[key] = copy.deepcopy(state_data[key])
        if key == "sentinel_incidents":
            payload["sentinel_configured"] = bool(state_data.get("sentinel_secret_sha256"))
        if key == "comfort_profiles":
            payload["active_comfort_profile"] = str(state_data.get("active_comfort_profile") or "")
    return payload


class HouseControlPushHub:
    """In-memory pub/sub hub dispatching delta events to active WS subscribers."""

    def __init__(self) -> None:
        self._subscribers: dict[Any, tuple[Callable[[dict[str, Any]], None], bool]] = {}

    def subscriber_count(self) -> int:
        return len(self._subscribers)

    def subscribe(
        self,
        sub_id: Any,
        callback: Callable[[dict[str, Any]], None],
        is_admin: bool = True,
    ) -> Callable[[], None]:
        self._subscribers[sub_id] = (callback, bool(is_admin))

        def _unsubscribe() -> None:
            self._subscribers.pop(sub_id, None)

        return _unsubscribe

    def publish(self, state_data: dict[str, Any], changed: list[str]) -> dict[str, Any]:
        event = build_delta_event(state_data, changed)
        dead_ids: list[Any] = []
        for sub_id, (cb, is_admin) in list(self._subscribers.items()):
            scoped = sanitize_delta_for_user(event, is_admin)
            if scoped is None:
                continue
            try:
                cb(scoped)
            except Exception:
                dead_ids.append(sub_id)
        for sub_id in dead_ids:
            self._subscribers.pop(sub_id, None)
        return event
