"""Persistent, atomic household state store for House Control."""

from __future__ import annotations

import json
import time
from typing import Any
import uuid

from .const import APPLIANCE_CLAIM_TTL_SEC

ALLOWED_SHARED_CONFIG_KEYS: frozenset[str] = frozenset(
    {
        "home_name",
        "homeName",
        "timezone",
        "config_version",
        "configVersion",
        "active_space_schema",
        "activeSpaceSchema",
        "ha_brain_mode",
        "haBrainMode",
        "quiet_hours_active",
        "quietHoursActive",
        "entity_health_summary",
        "entityHealthSummary",
        "fixture_roles",
        "fixtureRoles",
        "music_mood_sync_areas",
        "musicMoodSyncAreas",
        "user_access_policies",
        "userAccessPolicies",
    }
)

NON_ADMIN_SHARED_CONFIG_KEYS: frozenset[str] = frozenset(
    {
        "home_name",
        "homeName",
        "config_version",
        "configVersion",
        "ha_brain_mode",
        "haBrainMode",
        "quiet_hours_active",
        "quietHoursActive",
    }
)

_SENSITIVE_KEY_TOKENS: tuple[str, ...] = (
    "password",
    "token",
    "secret",
    "api_key",
    "apikey",
    "pin",
    "credential",
    "private_key",
    "ssh_key",
)

MAX_SHARED_CONFIG_KEYS = 32
MAX_SHARED_CONFIG_BYTES = 32768
MAX_BATONS_COUNT = 128
MAX_APPLIANCE_CLAIMS_COUNT = 128
MAX_RESCUE_LAMPS_COUNT = 128
MAX_AUTOMATION_RESPECT_COUNT = 128
RESCUE_SNAPSHOT_TTL_MS = 3_600_000
MAX_PROMISES_COUNT = 250
MAX_THERMOSTATS_COUNT = 64
MAX_LIGHT_SCHEDULES_COUNT = 128
MAX_PANELS_COUNT = 32
MAX_PRESENCE_AREAS = 64
MAX_PRESENCE_DEVICES = 64
MAX_TIMED_COMMANDS_COUNT = 128
MAX_BACKUP_BYTES = 524_288
PORTABLE_BACKUP_SCHEMA = "house_control.backup.v1"


def _contains_sensitive_key(obj: Any) -> bool:
    if isinstance(obj, dict):
        for k, v in obj.items():
            kl = str(k).lower()
            if any(tok in kl for tok in _SENSITIVE_KEY_TOKENS):
                return True
            if _contains_sensitive_key(v):
                return True
    elif isinstance(obj, list):
        for item in obj:
            if _contains_sensitive_key(item):
                return True
    return False


def validate_shared_config_patch(patch: Any) -> dict[str, Any]:
    """Validate and bound `shared_config` patch keys/values."""
    if not isinstance(patch, dict):
        raise ValueError("Patch must be a JSON object")
    if len(patch) > MAX_SHARED_CONFIG_KEYS:
        raise ValueError(f"Patch exceeds max key count ({MAX_SHARED_CONFIG_KEYS})")
    for k, v in patch.items():
        ks = str(k)
        if ks not in ALLOWED_SHARED_CONFIG_KEYS:
            raise ValueError(f"Disallowed shared_config key: {ks!r}")
        if _contains_sensitive_key(v):
            raise ValueError(f"Sensitive nested field disallowed in {ks!r}")
        if isinstance(v, str) and len(v) > 512:
            raise ValueError(f"Value too long for {ks!r}")
    encoded = json.dumps(patch, separators=(",", ":"), ensure_ascii=False)
    if len(encoded.encode("utf-8")) > MAX_SHARED_CONFIG_BYTES:
        raise ValueError(f"Patch exceeds max size ({MAX_SHARED_CONFIG_BYTES} bytes)")
    return dict(patch)


def sanitize_presence_state(raw: Any, is_admin: bool) -> dict[str, Any]:
    """Return room/person occupancy snapshot, stripping device/BLE/IRK identifiers for non-admins."""
    src = raw if isinstance(raw, dict) else {}
    areas_in = src.get("areas") if isinstance(src.get("areas"), dict) else {}
    people_in = src.get("people") if isinstance(src.get("people"), dict) else {}
    if is_admin:
        return {
            "areas": {str(k): dict(v) for k, v in areas_in.items() if isinstance(v, dict)},
            "people": {str(k): dict(v) for k, v in people_in.items() if isinstance(v, dict)},
            "updated_at_ms": int(src.get("updated_at_ms", 0) or 0),
        }
    safe_areas: dict[str, Any] = {}
    for aid, av in areas_in.items():
        if not isinstance(av, dict):
            continue
        safe_areas[str(aid)] = {
            "area_id": str(av.get("area_id") or aid),
            "area_name": str(av.get("area_name") or aid),
            "occupied": bool(av.get("occupied")),
            "confidence_pct": int(av.get("confidence_pct", 0) or 0),
            "mode": str(av.get("mode") or "weighted"),
            "occupants": list(av.get("occupants") or []),
        }
    safe_people: dict[str, Any] = {}
    for pid, pv in people_in.items():
        if not isinstance(pv, dict):
            continue
        safe_people[str(pid)] = {
            "person_id": str(pv.get("person_id") or pid),
            "person_name": str(pv.get("person_name") or pid),
            "area_id": str(pv.get("area_id") or ""),
            "area_name": str(pv.get("area_name") or ""),
            "confidence_pct": int(pv.get("confidence_pct", 0) or 0),
        }
    return {
        "areas": safe_areas,
        "people": safe_people,
        "updated_at_ms": int(src.get("updated_at_ms", 0) or 0),
    }


def is_user_allowed(
    data: dict[str, Any],
    user_id: str | None,
    is_admin: bool,
    area_id: str | None = None,
    entity_id: str | None = None,
    sub_view: str | None = None,
    now_ms: int | None = None,
) -> tuple[bool, str]:
    """Enforce server-side UserAccessPolicy restrictions for non-admin sessions."""
    if is_admin:
        return True, ""
    uid = str(user_id or "").strip()
    if not uid:
        return True, ""
    raw_cfg = data.get("shared_config") or {}
    raw_policies = raw_cfg.get("user_access_policies")
    if raw_policies is None:
        raw_policies = raw_cfg.get("userAccessPolicies")
    if not isinstance(raw_policies, list):
        return True, ""
    policy = next(
        (
            p for p in raw_policies
            if isinstance(p, dict)
            and bool(p.get("enabled", True))
            and str(p.get("user_id") or p.get("userId") or "").strip() == uid
        ),
        None,
    )
    if policy is None:
        return True, ""
    ref_ms = int(time.time() * 1000) if now_ms is None else int(now_ms)
    raw_exp = policy.get("expires_at_ms")
    if raw_exp is None:
        raw_exp = policy.get("expiresAtMs", 0)
    try:
        expires_ms = int(raw_exp or 0)
    except (TypeError, ValueError):
        expires_ms = 0
    if expires_ms > 0 and ref_ms > expires_ms:
        return False, "Access pass expired"
    raw_sub = policy.get("allowed_sub_views")
    if raw_sub is None:
        raw_sub = policy.get("allowedSubViews")
    if sub_view and isinstance(raw_sub, list) and len(raw_sub) > 0:
        allowed_subs = {str(s).strip().lower() for s in raw_sub if str(s).strip()}
        if sub_view.strip().lower() not in allowed_subs:
            return False, "Access restricted for this section"
    raw_areas = policy.get("allowed_area_ids")
    if raw_areas is None:
        raw_areas = policy.get("allowedAreaIds")
    allowed_areas = (
        {str(a).strip().lower() for a in raw_areas if str(a).strip()}
        if isinstance(raw_areas, list) and len(raw_areas) > 0
        else set()
    )
    norm_area = str(area_id or "").strip().lower() if area_id else ""
    if allowed_areas and norm_area and norm_area not in allowed_areas:
        return False, "Access restricted for this room"
    raw_ents = policy.get("allowed_entities_by_area")
    if raw_ents is None:
        raw_ents = policy.get("allowedEntitiesByArea")
    if entity_id and isinstance(raw_ents, dict) and raw_ents:
        norm_ent = str(entity_id).strip().lower()
        ent_map = {
            str(k).strip().lower(): {str(e).strip().lower() for e in v if str(e).strip()}
            for k, v in raw_ents.items()
            if isinstance(v, list) and len(v) > 0
        }
        if norm_area and norm_area in ent_map:
            if norm_ent not in ent_map[norm_area]:
                return False, "Access restricted for this device"
        elif not norm_area and allowed_areas:
            union_allowed = set().union(*(ent_map[a] for a in allowed_areas if a in ent_map)) if any(a in ent_map for a in allowed_areas) else set()
            if union_allowed and norm_ent not in union_allowed:
                return False, "Access restricted for this device"
    return True, ""


def sanitize_state_for_user(data: dict[str, Any], is_admin: bool) -> dict[str, Any]:
    """Return user-scoped state snapshot: non-admins only see safe config, batons, claims & room occupancy."""
    raw_cfg = data.get("shared_config") or {}
    if is_admin:
        safe_cfg = {
            k: v for k, v in raw_cfg.items()
            if k in ALLOWED_SHARED_CONFIG_KEYS and not _contains_sensitive_key(v)
        }
        return {
            "version": int(data.get("version", 0)),
            "updated_at_ms": int(data.get("updated_at_ms", 0)),
            "batons_updated_at_ms": int(data.get("batons_updated_at_ms", 0)),
            "claims_updated_at_ms": int(data.get("claims_updated_at_ms", 0)),
            "shared_config": safe_cfg,
            "batons": dict(data.get("batons") or {}),
            "appliance_claims": dict(data.get("appliance_claims") or {}),
            "promises": list(data.get("promises") or []),
            "thermostats": list(data.get("thermostats") or []),
            "light_schedules": list(data.get("light_schedules") or []),
            "rescue_lamps": dict(data.get("rescue_lamps") or {}),
            "schedule_run_log": list(data.get("schedule_run_log") or []),
            "energy_watch": dict(data.get("energy_watch") or {}),
            "kept_quiet": list(data.get("kept_quiet") or []),
            "automation_respect": dict(data.get("automation_respect") or {}),
            "wall_panels": dict(data.get("wall_panels") or {}),
            "sentinel_incidents": list(data.get("sentinel_incidents") or []),
            "sentinel_configured": bool(data.get("sentinel_secret_sha256")),
            "presence_config": dict(data.get("presence_config") or {"areas": [], "devices": [], "scanners": {}}),
            "presence_state": sanitize_presence_state(data.get("presence_state"), True),
            "tv_rooms": dict(data.get("tv_rooms") or {"rooms": [], "household_favorites": []}),
            "tv_sleep_timers": dict(data.get("tv_sleep_timers") or {}),
            "surplus_arbiter": dict(data.get("surplus_arbiter") or {"config": {"enabled": False}, "state": {}}),
            "pv_health": dict(data.get("pv_health") or {"daily_ratios": [], "state": {}}),
            "timed_commands": dict(data.get("timed_commands") or {}),
            "load_shedding": dict(data.get("load_shedding") or {"config": {"enabled": False}, "holds": {}, "journal": []}),
            "comfort_profiles": list(data.get("comfort_profiles") or []),
            "active_comfort_profile": str(data.get("active_comfort_profile") or ""),
            "magic_passes": _safe_magic_pass_list(data),
            "alert_calls": dict(data.get("alert_calls") or {"active": [], "recent": [], "updated_at_ms": 0, "trace_latency": False}),
            "alert_diagnostics": dict(data.get("alert_diagnostics") or {"trace_latency": False, "recent_traces": []}),
            "paired_devices": _safe_paired_devices_list(data),
        }
    non_admin_cfg = {
        k: v for k, v in raw_cfg.items()
        if k in NON_ADMIN_SHARED_CONFIG_KEYS and not _contains_sensitive_key(v)
    }
    return {
        "version": int(data.get("version", 0)),
        "updated_at_ms": int(data.get("updated_at_ms", 0)),
        "batons_updated_at_ms": int(data.get("batons_updated_at_ms", 0)),
        "claims_updated_at_ms": int(data.get("claims_updated_at_ms", 0)),
        "shared_config": non_admin_cfg,
        "batons": dict(data.get("batons") or {}),
        "appliance_claims": dict(data.get("appliance_claims") or {}),
        "promises": [],
        "thermostats": [],
        "light_schedules": [],
        "rescue_lamps": {},
        "schedule_run_log": [],
        "energy_watch": dict(data.get("energy_watch") or {}),
        "kept_quiet": [],
        "automation_respect": {},
        "wall_panels": {},
        "sentinel_incidents": [],
        "sentinel_configured": False,
        "presence_state": sanitize_presence_state(data.get("presence_state"), False),
        "tv_rooms": dict(data.get("tv_rooms") or {"rooms": [], "household_favorites": []}),
        "tv_sleep_timers": dict(data.get("tv_sleep_timers") or {}),
        "surplus_arbiter": {"config": dict(((data.get("surplus_arbiter") or {}).get("config")) or {"enabled": False}), "state": dict(((data.get("surplus_arbiter") or {}).get("state")) or {})},
        "pv_health": {"daily_ratios": [], "state": dict(((data.get("pv_health") or {}).get("state")) or {})},
        "timed_commands": dict(data.get("timed_commands") or {}),
        "load_shedding": {"config": {"enabled": bool(((data.get("load_shedding") or {}).get("config") or {}).get("enabled"))}, "holds": dict(((data.get("load_shedding") or {}).get("holds")) or {}), "journal": []},
        "comfort_profiles": list(data.get("comfort_profiles") or []),
        "active_comfort_profile": str(data.get("active_comfort_profile") or ""),
        "alert_calls": dict(data.get("alert_calls") or {"active": [], "recent": [], "updated_at_ms": 0, "trace_latency": False}),
    }


def sanitize_delta_for_user(delta: dict[str, Any], is_admin: bool) -> dict[str, Any] | None:
    """Scope push delta events so non-admins never receive admin-only sections."""
    if is_admin:
        out_admin = dict(delta)
        if "shared_config" in out_admin and isinstance(out_admin["shared_config"], dict):
            out_admin["shared_config"] = {
                k: v for k, v in out_admin["shared_config"].items()
                if k in ALLOWED_SHARED_CONFIG_KEYS and not _contains_sensitive_key(v)
            }
        return out_admin
    allowed_changed = [
        k for k in (delta.get("changed") or [])
        if k in ("batons", "appliance_claims", "shared_config", "energy_watch", "presence_state", "tv_rooms", "tv_sleep_timers", "surplus_arbiter", "pv_health", "timed_commands", "load_shedding", "comfort_profiles", "alert_calls")
    ]
    if not allowed_changed:
        return None
    out: dict[str, Any] = {
        "version": int(delta.get("version", 0)),
        "updated_at_ms": int(delta.get("updated_at_ms", 0)),
        "batons_updated_at_ms": int(delta.get("batons_updated_at_ms", 0)),
        "claims_updated_at_ms": int(delta.get("claims_updated_at_ms", 0)),
        "changed": allowed_changed,
    }
    if "batons" in delta:
        out["batons"] = dict(delta["batons"] or {})
    if "appliance_claims" in delta:
        out["appliance_claims"] = dict(delta["appliance_claims"] or {})
    if "energy_watch" in delta:
        out["energy_watch"] = dict(delta["energy_watch"] or {})
    if "presence_state" in delta:
        out["presence_state"] = sanitize_presence_state(delta.get("presence_state"), False)
    if "tv_rooms" in delta:
        out["tv_rooms"] = dict(delta.get("tv_rooms") or {"rooms": [], "household_favorites": []})
    if "tv_sleep_timers" in delta:
        out["tv_sleep_timers"] = dict(delta.get("tv_sleep_timers") or {})
    if "surplus_arbiter" in delta:
        sa = delta.get("surplus_arbiter") or {}
        out["surplus_arbiter"] = {"config": dict(sa.get("config") or {"enabled": False}), "state": dict(sa.get("state") or {})}
    if "pv_health" in delta:
        out["pv_health"] = {"daily_ratios": [], "state": dict(((delta.get("pv_health") or {}).get("state")) or {})}
    if "timed_commands" in delta:
        out["timed_commands"] = dict(delta.get("timed_commands") or {})
    if "load_shedding" in delta:
        ls = delta.get("load_shedding") or {}
        out["load_shedding"] = {"config": {"enabled": bool((ls.get("config") or {}).get("enabled"))}, "holds": dict(ls.get("holds") or {}), "journal": []}
    if "comfort_profiles" in delta:
        out["comfort_profiles"] = list(delta.get("comfort_profiles") or [])
        if "active_comfort_profile" in delta:
            out["active_comfort_profile"] = str(delta.get("active_comfort_profile") or "")
    if "alert_calls" in delta:
        out["alert_calls"] = dict(delta.get("alert_calls") or {"active": [], "recent": [], "updated_at_ms": 0, "trace_latency": False})
    if "shared_config" in delta:
        raw_cfg = delta.get("shared_config") or {}
        out["shared_config"] = {
            k: v for k, v in raw_cfg.items()
            if k in NON_ADMIN_SHARED_CONFIG_KEYS and not _contains_sensitive_key(v)
        }
    return out


def default_state() -> dict[str, Any]:
    return {
        "version": 0,
        "updated_at_ms": 0,
        "batons_updated_at_ms": 0,
        "claims_updated_at_ms": 0,
        "shared_config": {},
        "batons": {},
        "appliance_claims": {},
        "promises": [],
        "thermostats": [],
        "light_schedules": [],
        "rescue_lamps": {},
        "schedule_run_log": [],
        "energy_watch": {},
        "kept_quiet": [],
        "automation_respect": {},
        "wall_panels": {},
        "sentinel_incidents": [],
        "sentinel_secret_sha256": "",
        "presence_config": {"areas": [], "devices": [], "scanners": {}},
        "presence_state": {"areas": {}, "people": {}, "updated_at_ms": 0},
        "presence_runtime": {},
        "tv_rooms": {"rooms": [], "household_favorites": []},
        "tv_sleep_timers": {},
        "surplus_arbiter": {"config": {"enabled": False}, "state": {}},
        "pv_health": {"daily_ratios": [], "state": {}},
        "timed_commands": {},
        "load_shedding": {"config": {"enabled": False}, "holds": {}, "journal": []},
        "comfort_profiles": [],
        "active_comfort_profile": "",
        "magic_passes": {},
        "magic_pass_secret_hex": "",
        "alert_calls": {"active": [], "recent": [], "updated_at_ms": 0, "trace_latency": False},
        "alert_diagnostics": {"trace_latency": False, "recent_traces": []},
        "paired_devices": {},
        "paired_devices_pending": {},
        "revoked_device_ids": [],
    }


def _safe_paired_devices_list(data: dict[str, Any]) -> list[dict[str, Any]]:
    from .device_pairing import DevicePairingManager
    raw = data.get("paired_devices") or {}
    if not isinstance(raw, dict):
        return []
    return [DevicePairingManager.public_device(v) for v in raw.values() if isinstance(v, dict)]


def _safe_magic_pass_list(data: dict[str, Any]) -> list[dict[str, Any]]:
    from .magic_pass import public_pass_summary
    raw = data.get("magic_passes") or {}
    if not isinstance(raw, dict):
        return []
    return [public_pass_summary(v) for v in raw.values() if isinstance(v, dict)]


class HouseControlState:
    """Pure state mutator with optimistic versioning and atomic field updates."""

    def __init__(self, initial: dict[str, Any] | None = None) -> None:
        base = default_state()
        if isinstance(initial, dict):
            for k in base:
                if k in initial:
                    base[k] = initial[k]
        self.data: dict[str, Any] = base

    def _bump(self, now_ms: int | None = None) -> int:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        self.data["version"] = int(self.data.get("version", 0)) + 1
        self.data["updated_at_ms"] = ts
        return self.data["version"]

    def update_shared_config(self, patch: dict[str, Any], now_ms: int | None = None) -> dict[str, Any]:
        cur = dict(self.data.get("shared_config") or {})
        cur.update(patch)
        self.data["shared_config"] = cur
        self._bump(now_ms)
        return self.data

    def ack_baton(
        self,
        baton_id: str,
        title: str,
        done: bool,
        actor: str,
        now_ms: int | None = None,
        status: str = "done",
        snooze_until_ms: int = 0,
    ) -> dict[str, Any]:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        batons = dict(self.data.get("batons") or {})
        if baton_id not in batons and len(batons) >= MAX_BATONS_COUNT:
            # Evict oldest entry (prefer cleared/pending entries first) to keep storage bounded.
            victim_key = min(
                batons.keys(),
                key=lambda k: (1 if int((batons[k] or {}).get("done_at_ms", 0)) > 0 else 0, int((batons[k] or {}).get("done_at_ms", 0))),
            )
            batons.pop(victim_key, None)
        raw_status = str(status or "").strip().lower()
        clean_status = raw_status if raw_status in {"done", "claimed", "snoozed", ""} else "done"
        if not done and clean_status != "snoozed":
            clean_status = ""
        elif done and not clean_status:
            clean_status = "done"
        clean_snooze = 0
        if clean_status == "snoozed":
            clean_snooze = max(0, min(int(snooze_until_ms or 0), ts + 86_400_000))
        active = bool(done or clean_status == "snoozed")
        batons[baton_id] = {
            "id": baton_id,
            "title": title,
            "done_at_ms": ts if active else 0,
            "done_by": actor if active else "",
            "status": clean_status,
            "snooze_until_ms": clean_snooze,
        }
        self.data["batons"] = batons
        self.data["batons_updated_at_ms"] = ts
        self._bump(ts)
        return batons[baton_id]

    def claim_appliance(
        self,
        entity_id: str,
        appliance_name: str,
        actor: str,
        now_ms: int | None = None,
    ) -> dict[str, Any]:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        ttl_ms = APPLIANCE_CLAIM_TTL_SEC * 1000
        claims = {
            k: v
            for k, v in (self.data.get("appliance_claims") or {}).items()
            if (ts - int((v or {}).get("claimed_at_ms", 0))) <= ttl_ms
        }
        if entity_id not in claims and len(claims) >= MAX_APPLIANCE_CLAIMS_COUNT:
            oldest_key = min(claims.keys(), key=lambda k: int((claims[k] or {}).get("claimed_at_ms", 0)))
            claims.pop(oldest_key, None)
        claims[entity_id] = {
            "entity_id": entity_id,
            "appliance_name": appliance_name,
            "claimed_by": actor,
            "claimed_at_ms": ts,
        }
        self.data["appliance_claims"] = claims
        self.data["claims_updated_at_ms"] = ts
        self._bump(ts)
        return claims[entity_id]

    def prune_expired_claims(self, now_ms: int | None = None) -> bool:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        claims = dict(self.data.get("appliance_claims") or {})
        ttl_ms = APPLIANCE_CLAIM_TTL_SEC * 1000
        kept = {
            k: v for k, v in claims.items()
            if (ts - int(v.get("claimed_at_ms", 0))) <= ttl_ms
        }
        if len(kept) != len(claims):
            self.data["appliance_claims"] = kept
            self.data["claims_updated_at_ms"] = ts
            self._bump(ts)
            return True
        return False

    def add_promise(self, promise: dict[str, Any], now_ms: int | None = None) -> list[dict[str, Any]]:
        item = dict(promise)
        if not str(item.get("id") or "").strip():
            item["id"] = uuid.uuid4().hex[:12]
        promises = [p for p in (self.data.get("promises") or []) if p.get("id") != item["id"]]
        promises.append(item)
        self.data["promises"] = promises
        self._bump(now_ms)
        return promises

    def remove_promise(self, promise_id: str, now_ms: int | None = None) -> bool:
        before = list(self.data.get("promises") or [])
        after = [p for p in before if p.get("id") != promise_id]
        if len(after) != len(before):
            self.data["promises"] = after
            self._bump(now_ms)
            return True
        return False

    def sync_promises(self, promises: list[dict[str, Any]], now_ms: int | None = None) -> list[dict[str, Any]]:
        normalized: list[dict[str, Any]] = []
        seen_ids: set[str] = set()
        for raw in promises:
            item = dict(raw)
            pid = str(item.get("id") or "").strip() or uuid.uuid4().hex[:12]
            if pid in seen_ids:
                continue
            seen_ids.add(pid)
            item["id"] = pid
            normalized.append(item)
        self.data["promises"] = normalized
        self._bump(now_ms)
        return normalized

    def sync_thermostats(self, thermostats: list[dict[str, Any]], now_ms: int | None = None) -> list[dict[str, Any]]:
        normalized = [dict(vt) for vt in thermostats]
        self.data["thermostats"] = normalized
        self._bump(now_ms)
        return normalized

    def sync_light_schedules(self, schedules: list[dict[str, Any]], now_ms: int | None = None) -> list[dict[str, Any]]:
        existing = {s.get("id"): s for s in (self.data.get("light_schedules") or []) if isinstance(s, dict) and s.get("id")}
        merged = []
        for s in schedules:
            item = dict(s)
            prev = existing.get(item.get("id"))
            if prev:
                item.setdefault("last_run_slot", prev.get("last_run_slot"))
            merged.append(item)
        self.data["light_schedules"] = merged
        self._bump(now_ms)
        return merged

    def set_schedule_skip(self, schedule_id: str, mode: str, now_ms: int | None = None) -> bool:
        for s in self.data.get("light_schedules") or []:
            if s.get("id") == schedule_id:
                s["skip_mode"] = mode if mode in ("none", "cycle", "off_only") else "none"
                self._bump(now_ms)
                return True
        return False

    def set_schedule_override(self, schedule_id: str, epoch_min: int | None, now_ms: int | None = None) -> bool:
        for s in self.data.get("light_schedules") or []:
            if s.get("id") == schedule_id:
                s["override_next_epoch_min"] = int(epoch_min) if epoch_min and int(epoch_min) > 0 else None
                self._bump(now_ms)
                return True
        return False

    def append_schedule_log(self, entry: dict[str, Any], now_ms: int | None = None) -> None:
        log = list(self.data.get("schedule_run_log") or [])
        log.insert(0, dict(entry))
        self.data["schedule_run_log"] = log[:60]
        self._bump(now_ms)

    def set_rescue_snapshot(self, entity_id: str, snap: dict[str, Any] | None, now_ms: int | None = None) -> None:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        lamps = {
            k: v
            for k, v in (self.data.get("rescue_lamps") or {}).items()
            if (ts - int((v or {}).get("captured_at_ms", ts))) <= RESCUE_SNAPSHOT_TTL_MS
        }
        if snap is None:
            lamps.pop(entity_id, None)
        else:
            if entity_id not in lamps and len(lamps) >= MAX_RESCUE_LAMPS_COUNT:
                oldest_key = min(lamps.keys(), key=lambda k: int((lamps[k] or {}).get("captured_at_ms", 0)))
                lamps.pop(oldest_key, None)
            lamps[entity_id] = dict(snap)
        self.data["rescue_lamps"] = lamps
        self._bump(ts)

    def update_energy_watch(self, patch: dict[str, Any], now_ms: int | None = None) -> dict[str, Any]:
        ew = dict(self.data.get("energy_watch") or {})
        ew.update(patch)
        self.data["energy_watch"] = ew
        self._bump(now_ms)
        return ew

    def record_kept_quiet(self, entry: dict[str, Any], now_ms: int | None = None) -> list[dict[str, Any]]:
        from .lena_safeties import append_kept_quiet

        updated = append_kept_quiet(list(self.data.get("kept_quiet") or []), entry)
        self.data["kept_quiet"] = updated
        self._bump(now_ms)
        return updated

    def set_automation_respect(
        self,
        rule_key: str,
        rule_title: str,
        paused: bool,
        now_ms: int | None = None,
    ) -> dict[str, Any]:
        from .lena_safeties import create_respect_window

        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cur = {
            k: v
            for k, v in (self.data.get("automation_respect") or {}).items()
            if ts < int((v or {}).get("paused_until_ms", 0))
        }
        if paused:
            if rule_key not in cur and len(cur) >= MAX_AUTOMATION_RESPECT_COUNT:
                oldest_key = min(cur.keys(), key=lambda k: int((cur[k] or {}).get("undone_at_ms", 0)))
                cur.pop(oldest_key, None)
            cur[rule_key] = create_respect_window(rule_key, rule_title, now_ms=ts)
        else:
            cur.pop(rule_key, None)
        self.data["automation_respect"] = cur
        self._bump(ts)
        return cur

    def report_panel_state(
        self,
        raw: dict[str, Any],
        now_ms: int | None = None,
    ) -> dict[str, Any]:
        from .panel_state import normalize_panel_report, sanitize_panel_slug

        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        panels = dict(self.data.get("wall_panels") or {})
        slug = sanitize_panel_slug(raw.get("slug") or raw.get("name"))
        if slug not in panels and len(panels) >= MAX_PANELS_COUNT:
            oldest_key = min(panels.keys(), key=lambda k: int((panels[k] or {}).get("updated_at_ms", 0)))
            panels.pop(oldest_key, None)
        entry = normalize_panel_report(raw, now_ms=ts, existing=panels.get(slug))
        panels[slug] = entry
        self.data["wall_panels"] = panels
        self._bump(ts)
        return entry

    def set_panel_option(
        self,
        slug: str,
        option: str,
        value: bool,
        now_ms: int | None = None,
    ) -> dict[str, Any]:
        from .panel_state import PANEL_OPTION_KEYS, normalize_panel_report, sanitize_panel_slug

        if option not in PANEL_OPTION_KEYS:
            raise ValueError(f"Unknown panel option: {option!r}")
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        panels = dict(self.data.get("wall_panels") or {})
        clean_slug = sanitize_panel_slug(slug)
        cur = dict(panels.get(clean_slug) or {"slug": clean_slug, "name": clean_slug})
        cur[option] = bool(value)
        entry = normalize_panel_report(cur, now_ms=ts, existing=panels.get(clean_slug))
        panels[clean_slug] = entry
        self.data["wall_panels"] = panels
        self._bump(ts)
        return entry

    def set_sentinel_secret_sha256(self, sha256_hex: str, now_ms: int | None = None) -> None:
        self.data["sentinel_secret_sha256"] = str(sha256_hex or "").strip()
        self._bump(now_ms)

    def ingest_sentinel_incidents(
        self,
        incoming: list[dict[str, Any]],
        now_ms: int | None = None,
    ) -> list[dict[str, Any]]:
        from .sentinel import upsert_sentinel_incidents

        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        updated = upsert_sentinel_incidents(list(self.data.get("sentinel_incidents") or []), incoming)
        self.data["sentinel_incidents"] = updated
        self._bump(ts)
        return updated

    def ack_sentinel_incident(
        self,
        incident_id: str = "",
        dismiss: bool = False,
        clear_resolved: bool = False,
        now_ms: int | None = None,
    ) -> list[dict[str, Any]]:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cur = [dict(i) for i in (self.data.get("sentinel_incidents") or []) if isinstance(i, dict)]
        if clear_resolved:
            cur = [i for i in cur if i.get("status") != "resolved"]
        if incident_id:
            if dismiss:
                cur = [i for i in cur if i.get("id") != incident_id]
            else:
                for i in cur:
                    if i.get("id") == incident_id:
                        i["acknowledged"] = True
        self.data["sentinel_incidents"] = cur
        self._bump(ts)
        return cur

    def export_backup(self, now_ms: int | None = None) -> dict[str, Any]:
        """Export portable household config & brain rules (excluding Sentinel secrets & transient runtime)."""
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        raw_cfg = self.data.get("shared_config") or {}
        safe_cfg = {
            k: v for k, v in raw_cfg.items()
            if k in ALLOWED_SHARED_CONFIG_KEYS and not _contains_sensitive_key(v)
        }
        panels_pref: dict[str, dict[str, Any]] = {}
        for slug, panel in (self.data.get("wall_panels") or {}).items():
            if isinstance(panel, dict):
                panels_pref[slug] = {
                    "slug": str(panel.get("slug") or slug),
                    "name": str(panel.get("name") or slug),
                    "photos_at_night": bool(panel.get("photos_at_night", False)),
                    "knock_at_night": bool(panel.get("knock_at_night", False)),
                    "reload_after_restart": bool(panel.get("reload_after_restart", True)),
                }
        return {
            "schema": PORTABLE_BACKUP_SCHEMA,
            "exported_at_ms": ts,
            "shared_config": safe_cfg,
            "promises": list(self.data.get("promises") or []),
            "thermostats": list(self.data.get("thermostats") or []),
            "light_schedules": list(self.data.get("light_schedules") or []),
            "energy_watch": dict(self.data.get("energy_watch") or {}),
            "wall_panels": panels_pref,
            "presence_config": dict(self.data.get("presence_config") or {"areas": [], "devices": [], "scanners": {}}),
            "tv_rooms": dict(self.data.get("tv_rooms") or {"rooms": [], "household_favorites": []}),
        }

    def restore_backup(self, envelope: Any, now_ms: int | None = None) -> list[str]:
        """Validate and atomically restore a portable `house_control.backup.v1` JSON backup."""
        from .brain import normalize_thermostat, validate_promise
        from .light_schedules import normalize_light_schedule
        from .panel_state import normalize_panel_report
        from .presence import normalize_presence_config

        if not isinstance(envelope, dict):
            raise ValueError("Backup payload must be a JSON object")
        if envelope.get("schema") != PORTABLE_BACKUP_SCHEMA:
            raise ValueError(f"Unsupported backup schema: {envelope.get('schema')!r}")
        encoded = json.dumps(envelope, separators=(",", ":"), ensure_ascii=False)
        if len(encoded.encode("utf-8")) > MAX_BACKUP_BYTES:
            raise ValueError(f"Backup exceeds max size ({MAX_BACKUP_BYTES} bytes)")
        if _contains_sensitive_key(envelope):
            raise ValueError("Sensitive credentials or secret keys cannot appear inside portable backups")

        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        staged: dict[str, Any] = {}
        changed: list[str] = []

        if "shared_config" in envelope and isinstance(envelope["shared_config"], dict):
            staged["shared_config"] = validate_shared_config_patch(envelope["shared_config"])
            changed.append("shared_config")

        if "promises" in envelope:
            raw_p = envelope["promises"]
            if not isinstance(raw_p, list) or len(raw_p) > MAX_PROMISES_COUNT:
                raise ValueError("Invalid or oversized promises list in backup")
            staged["promises"] = [validate_promise(p) for p in raw_p]
            changed.append("promises")

        if "thermostats" in envelope:
            raw_t = envelope["thermostats"]
            if not isinstance(raw_t, list) or len(raw_t) > MAX_THERMOSTATS_COUNT:
                raise ValueError("Invalid or oversized thermostats list in backup")
            staged["thermostats"] = [normalize_thermostat(vt) for vt in raw_t]
            changed.append("thermostats")

        if "light_schedules" in envelope:
            raw_ls = envelope["light_schedules"]
            if not isinstance(raw_ls, list) or len(raw_ls) > MAX_LIGHT_SCHEDULES_COUNT:
                raise ValueError("Invalid or oversized light_schedules list in backup")
            staged["light_schedules"] = [normalize_light_schedule(s) for s in raw_ls]
            changed.append("light_schedules")

        if "energy_watch" in envelope and isinstance(envelope["energy_watch"], dict):
            import math
            from .brain import is_valid_entity_id
            ew_in = envelope["energy_watch"]
            safe_ew: dict[str, Any] = {}
            for k in ("fuse_amps", "limit_amps", "cheap_threshold", "car_threshold", "gas_price"):
                if k in ew_in and ew_in[k] is not None:
                    v = ew_in[k]
                    if isinstance(v, bool) or not isinstance(v, (int, float)) or not math.isfinite(float(v)):
                        raise ValueError(f"Invalid numeric energy_watch field {k!r}")
                    safe_ew[k] = float(v)
            for k in ("gas_sensor", "spot_sensor"):
                if k in ew_in and ew_in[k] is not None:
                    s = str(ew_in[k]).strip()[:160]
                    if s and not is_valid_entity_id(s):
                        raise ValueError(f"Invalid entity_id for energy_watch {k!r}")
                    safe_ew[k] = s
            if "phase_entities" in ew_in and ew_in["phase_entities"] is not None:
                if not isinstance(ew_in["phase_entities"], list) or len(ew_in["phase_entities"]) > 6:
                    raise ValueError("Invalid energy_watch phase_entities")
                clean_p = []
                for item in ew_in["phase_entities"]:
                    s = str(item).strip()[:160]
                    if s and not is_valid_entity_id(s):
                        raise ValueError(f"Invalid phase entity_id: {s!r}")
                    if s:
                        clean_p.append(s)
                safe_ew["phase_entities"] = clean_p
            staged["energy_watch"] = safe_ew
            changed.append("energy_watch")

        if "wall_panels" in envelope and isinstance(envelope["wall_panels"], dict):
            panels_out: dict[str, dict[str, Any]] = {}
            for k, v in list(envelope["wall_panels"].items())[:MAX_PANELS_COUNT]:
                if isinstance(v, dict):
                    entry = normalize_panel_report(v, now_ms=ts, existing=panels_out.get(k))
                    panels_out[entry["slug"]] = entry
            staged["wall_panels"] = panels_out
            changed.append("wall_panels")

        if "presence_config" in envelope:
            staged["presence_config"] = normalize_presence_config(envelope["presence_config"])
            staged["presence_runtime"] = {}
            changed.append("presence_state")

        if "tv_rooms" in envelope:
            from .tv_rooms import normalize_tv_rooms_config

            staged["tv_rooms"] = normalize_tv_rooms_config(envelope["tv_rooms"])
            changed.append("tv_rooms")

        # Commit atomically only after every section passes validation.
        if "shared_config" in staged:
            self.data["shared_config"] = staged["shared_config"]
        if "promises" in staged:
            self.sync_promises(staged["promises"], now_ms=ts)
        if "thermostats" in staged:
            self.sync_thermostats(staged["thermostats"], now_ms=ts)
        if "light_schedules" in staged:
            self.sync_light_schedules(staged["light_schedules"], now_ms=ts)
        for key in ("energy_watch", "wall_panels", "presence_config", "presence_runtime", "tv_rooms"):
            if key in staged:
                self.data[key] = staged[key]
        self._bump(ts)
        return sorted(dict.fromkeys(changed))

    def configure_presence(self, raw_cfg: Any, now_ms: int | None = None) -> dict[str, Any]:
        from .presence import normalize_presence_config

        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cfg = normalize_presence_config(raw_cfg)
        self.data["presence_config"] = cfg
        self._bump(ts)
        return cfg

    def record_presence_spot(
        self,
        area_id: str,
        readings: dict[str, float],
        spot_index: int | None = None,
        now_ms: int | None = None,
    ) -> dict[str, Any]:
        from .presence import MAX_SPOTS_PER_AREA

        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cfg = dict(self.data.get("presence_config") or {"areas": [], "devices": [], "scanners": {}})
        areas = [dict(a) for a in (cfg.get("areas") or [])]
        clean_spot = {
            str(k).strip()[:80]: max(-110.0, min(-20.0, float(v)))
            for k, v in (readings or {}).items()
            if str(k).strip()
        }
        target = next((a for a in areas if a.get("area_id") == area_id), None)
        if target is None:
            target = {"area_id": area_id, "area_name": area_id, "mode": "weighted", "threshold_pct": 50, "sensor_entity_ids": [], "spots": []}
            areas.append(target)
        spots = list(target.get("spots") or [])
        if spot_index is not None and 0 <= int(spot_index) < len(spots):
            spots[int(spot_index)] = clean_spot
        elif len(spots) < MAX_SPOTS_PER_AREA:
            spots.append(clean_spot)
        else:
            spots[-1] = clean_spot
        target["spots"] = spots
        cfg["areas"] = areas
        self.data["presence_config"] = cfg
        self._bump(ts)
        return target

    def ingest_ble_sightings(
        self,
        sightings: list[dict[str, Any]],
        ha_states: dict[str, dict[str, Any]],
        own_entity_ids: set[str] | None = None,
        now_ms: int | None = None,
    ) -> tuple[dict[str, Any], list[dict[str, Any]]]:
        from .presence import run_presence_fusion

        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cfg = dict(self.data.get("presence_config") or {"areas": [], "devices": [], "scanners": {}})
        rt = dict(self.data.get("presence_runtime") or {})
        next_state, next_rt, filtered = run_presence_fusion(cfg, rt, sightings, ha_states, own_entity_ids or set(), ts)
        self.data["presence_runtime"] = next_rt
        self.data["presence_state"] = next_state
        self._bump(ts)
        return next_state, filtered

    def configure_tv_rooms(self, raw_cfg: Any, now_ms: int | None = None) -> dict[str, Any]:
        from .tv_rooms import normalize_tv_rooms_config

        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cfg = normalize_tv_rooms_config(raw_cfg)
        self.data["tv_rooms"] = cfg
        self._bump(ts)
        return cfg

    def arm_tv_sleep_timer(
        self,
        room_id: str,
        minutes: int,
        actor: str = "Family",
        now_ms: int | None = None,
    ) -> dict[str, Any]:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        mins = max(1, min(240, int(minutes)))
        timers = dict(self.data.get("tv_sleep_timers") or {})
        entry = {
            "room_id": room_id,
            "fire_at_ms": ts + mins * 60_000,
            "minutes": mins,
            "actor": str(actor or "Family")[:64],
        }
        timers[room_id] = entry
        self.data["tv_sleep_timers"] = timers
        self._bump(ts)
        return entry

    def clear_tv_sleep_timer(self, room_id: str, now_ms: int | None = None) -> bool:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        timers = dict(self.data.get("tv_sleep_timers") or {})
        if room_id not in timers:
            return False
        timers.pop(room_id, None)
        self.data["tv_sleep_timers"] = timers
        self._bump(ts)
        return True

    def pop_due_tv_sleep_timers(self, now_ms: int | None = None) -> list[str]:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        timers = dict(self.data.get("tv_sleep_timers") or {})
        due = [rid for rid, info in timers.items() if int((info or {}).get("fire_at_ms", 0)) <= ts]
        if due:
            for rid in due:
                timers.pop(rid, None)
            self.data["tv_sleep_timers"] = timers
            self._bump(ts)
        return due

    def configure_surplus_arbiter(self, raw_cfg: dict[str, Any], now_ms: int | None = None) -> dict[str, Any]:
        from .energy_arbiter import normalize_arbiter_config
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cur = dict(self.data.get("surplus_arbiter") or {"config": {}, "state": {}})
        cur["config"] = normalize_arbiter_config(raw_cfg)
        self.data["surplus_arbiter"] = cur
        self._bump(ts)
        return cur

    def record_pv_day(self, day_entry: dict[str, Any], now_ms: int | None = None) -> dict[str, Any]:
        from .energy_arbiter import evaluate_pv_health, normalize_pv_day
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        normalized = normalize_pv_day(day_entry)
        cur = dict(self.data.get("pv_health") or {"daily_ratios": [], "state": {}})
        ratios = [r for r in (cur.get("daily_ratios") or []) if r.get("date_iso") != normalized["date_iso"]]
        ratios.append(normalized)
        ratios = sorted(ratios, key=lambda d: str(d.get("date_iso", "")))[-500:]
        prev_st = dict(cur.get("state") or {})
        next_st = evaluate_pv_health(ratios, prev_st.get("capacity_reset_date"), prev_st)
        cur = {"daily_ratios": ratios, "state": next_st}
        self.data["pv_health"] = cur
        self._bump(ts)
        return cur

    def reset_pv_baseline(self, reset_date_iso: str, now_ms: int | None = None) -> dict[str, Any]:
        from .energy_arbiter import evaluate_pv_health
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cur = dict(self.data.get("pv_health") or {"daily_ratios": [], "state": {}})
        ratios = list(cur.get("daily_ratios") or [])
        next_st = evaluate_pv_health(ratios, str(reset_date_iso)[:10], dict(cur.get("state") or {}))
        cur["state"] = next_st
        self.data["pv_health"] = cur
        self._bump(ts)
        return cur

    def arm_timed_command(self, raw_cmd: dict[str, Any], actor: str = "Family", now_ms: int | None = None) -> dict[str, Any]:
        from .energy_arbiter import normalize_timed_command
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        entry = normalize_timed_command(raw_cmd, ts, actor=actor)
        cmds = dict(self.data.get("timed_commands") or {})
        if entry["entity_id"] not in cmds and len(cmds) >= MAX_TIMED_COMMANDS_COUNT:
            raise ValueError(f"Timed command limit exceeded ({MAX_TIMED_COMMANDS_COUNT})")
        cmds[entry["entity_id"]] = entry
        self.data["timed_commands"] = cmds
        self._bump(ts)
        return entry

    def cancel_timed_command(self, entity_id: str, now_ms: int | None = None) -> bool:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        clean_eid = str(entity_id or "").strip().lower()
        cmds = dict(self.data.get("timed_commands") or {})
        if clean_eid not in cmds:
            return False
        cmds.pop(clean_eid, None)
        self.data["timed_commands"] = cmds
        self._bump(ts)
        return True

    def pop_due_timed_commands(self, now_ms: int | None = None) -> list[dict[str, Any]]:
        from .energy_arbiter import evaluate_timed_commands
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        keep, due = evaluate_timed_commands(self.data.get("timed_commands") or {}, ts)
        if due:
            self.data["timed_commands"] = keep
            self._bump(ts)
        return due

    def configure_load_shedding(self, raw_cfg: dict[str, Any], now_ms: int | None = None) -> dict[str, Any]:
        from .energy_arbiter import normalize_load_shedding_config
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cur = dict(self.data.get("load_shedding") or {"config": {}, "holds": {}, "journal": []})
        cur["config"] = normalize_load_shedding_config(raw_cfg)
        self.data["load_shedding"] = cur
        self._bump(ts)
        return cur

    def configure_comfort_profiles(self, raw_profiles: list[dict[str, Any]], now_ms: int | None = None) -> list[dict[str, Any]]:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cleaned = [dict(p) for p in (raw_profiles or [])[:16] if isinstance(p, dict) and p.get("id")]
        self.data["comfort_profiles"] = cleaned
        self._bump(ts)
        return cleaned

    def set_active_comfort_profile(self, profile_id: str, actor: str, now_ms: int | None = None) -> str:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        cleaned = str(profile_id or "").strip()[:64]
        self.data["active_comfort_profile"] = cleaned
        self._bump(ts)
        return cleaned

    def ensure_magic_pass_secret(self) -> str:
        import secrets as _secrets
        cur = str(self.data.get("magic_pass_secret_hex") or "").strip()
        if len(cur) < 64:
            cur = _secrets.token_hex(32)
            self.data["magic_pass_secret_hex"] = cur
        return cur

    def issue_magic_pass(self, raw_spec: dict[str, Any], now_ms: int | None = None) -> tuple[dict[str, Any], str]:
        from .magic_pass import MAX_MAGIC_PASSES, issue_magic_pass as _issue
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        secret_hex = self.ensure_magic_pass_secret()
        record, token = _issue(secret_hex, raw_spec, now_ms=ts)
        passes = dict(self.data.get("magic_passes") or {})
        if len(passes) >= MAX_MAGIC_PASSES:
            victim = min(passes.keys(), key=lambda k: int((passes[k] or {}).get("created_at_ms", 0)))
            passes.pop(victim, None)
        passes[record["pass_id"]] = record
        self.data["magic_passes"] = passes
        self._bump(ts)
        return record, token

    def revoke_magic_pass(self, pass_id: str, now_ms: int | None = None) -> bool:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        passes = dict(self.data.get("magic_passes") or {})
        rec = passes.get(str(pass_id).strip())
        if not isinstance(rec, dict):
            return False
        updated = dict(rec)
        updated["revoked"] = True
        passes[updated["pass_id"]] = updated
        self.data["magic_passes"] = passes
        self._bump(ts)
        return True

    def mark_magic_pass_asleep(self, pass_id: str, now_ms: int | None = None) -> bool:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        passes = dict(self.data.get("magic_passes") or {})
        rec = passes.get(str(pass_id).strip())
        if not isinstance(rec, dict):
            return False
        updated = dict(rec)
        updated["asleep_marked_at_ms"] = ts
        passes[updated["pass_id"]] = updated
        self.data["magic_passes"] = passes
        self._bump(ts)
        return True

    def mark_magic_pass_checkout(self, pass_id: str, now_ms: int | None = None) -> dict[str, Any] | None:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        passes = dict(self.data.get("magic_passes") or {})
        rec = passes.get(str(pass_id).strip())
        if not isinstance(rec, dict):
            return None
        updated = dict(rec)
        updated["checked_out"] = True
        updated["revoked"] = True
        passes[updated["pass_id"]] = updated
        self.data["magic_passes"] = passes
        self._bump(ts)
        return updated

    def prune_expired_magic_passes(self, now_ms: int | None = None) -> list[dict[str, Any]]:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        passes = dict(self.data.get("magic_passes") or {})
        sweep_due: list[dict[str, Any]] = []
        changed = False
        for pid, rec in list(passes.items()):
            if not isinstance(rec, dict):
                continue
            exp_ms = int(rec.get("expires_at_ms") or 0)
            if exp_ms > 0 and ts > exp_ms and not rec.get("checked_out"):
                updated = dict(rec)
                updated["checked_out"] = True
                updated["revoked"] = True
                passes[pid] = updated
                changed = True
                if updated.get("checkout_sweep", True):
                    sweep_due.append(updated)
        if changed:
            self.data["magic_passes"] = passes
            self._bump(ts)
        return sweep_due
