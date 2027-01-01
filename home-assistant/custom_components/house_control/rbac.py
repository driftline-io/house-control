"""Pure-Python RBAC enforcement, config validation, and snapshot/delta redaction."""

from __future__ import annotations

import json
import time
from typing import Any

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

_CHILD_BLOCKED_DOMAINS: frozenset[str] = frozenset(
    {"lock", "camera", "alarm_control_panel", "siren"}
)

_TAB_TO_SUBVIEWS: dict[str, tuple[str, ...]] = {
    "overview": ("overview",),
    "home": ("overview",),
    "rooms": ("rooms", "lights", "covers", "climate", "devices", "media"),
    "areas": ("rooms", "lights", "covers", "climate", "devices", "media"),
    "lights": ("lights",),
    "covers": ("covers",),
    "blinds": ("covers",),
    "climate": ("climate",),
    "weather": ("weather",),
    "energy": ("energy",),
    "cars": ("cars",),
    "vehicles": ("cars",),
    "media": ("media",),
    "devices": ("devices",),
    "appliances": ("devices",),
    "security": ("security", "home_today"),
    "cameras": ("security",),
    "home_today": ("home_today", "security"),
    "family": ("family", "calendar"),
    "calendar": ("calendar",),
    "flows": ("flows",),
    "automations": ("flows",),
    "network": ("network",),
}

MAX_SHARED_CONFIG_KEYS = 32
MAX_SHARED_CONFIG_BYTES = 32768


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


def _find_policy(data: dict[str, Any], uid: str) -> dict[str, Any] | None:
    raw_cfg = data.get("shared_config") or {}
    raw_policies = raw_cfg.get("user_access_policies")
    if raw_policies is None:
        raw_policies = raw_cfg.get("userAccessPolicies")
    if not isinstance(raw_policies, list):
        return None
    return next(
        (
            p for p in raw_policies
            if isinstance(p, dict)
            and bool(p.get("enabled", True))
            and str(p.get("user_id") or p.get("userId") or "").strip() == uid
        ),
        None,
    )


def _policy_allowed_subviews(policy: dict[str, Any]) -> set[str]:
    raw_sub = policy.get("allowed_sub_views")
    if raw_sub is None:
        raw_sub = policy.get("allowedSubViews")
    if isinstance(raw_sub, list) and len(raw_sub) > 0:
        return {str(s).strip().lower() for s in raw_sub if str(s).strip()}
    raw_tabs = policy.get("allowed_tabs")
    if raw_tabs is None:
        raw_tabs = policy.get("allowedTabs")
    if isinstance(raw_tabs, list) and len(raw_tabs) > 0:
        mapped: set[str] = set()
        for tab in raw_tabs:
            key = str(tab).strip().lower()
            mapped.update(_TAB_TO_SUBVIEWS.get(key, (key,)))
        return mapped
    return set()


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
    policy = _find_policy(data, uid)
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

    is_child = (
        str(policy.get("role") or "").strip().lower() == "child"
        or bool(policy.get("forced_kid_mode") or policy.get("forcedKidMode"))
    )
    norm_ent = str(entity_id or "").strip().lower()
    ent_domain = norm_ent.split(".", 1)[0] if "." in norm_ent else ""
    if is_child:
        if sub_view and sub_view.strip().lower() == "security":
            return False, "Access restricted for child profile"
        if ent_domain in _CHILD_BLOCKED_DOMAINS:
            return False, "Access restricted for child profile"

    allowed_subs = _policy_allowed_subviews(policy)
    if sub_view and allowed_subs and sub_view.strip().lower() not in allowed_subs:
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
    ent_map: dict[str, set[str]] = {}
    if isinstance(raw_ents, dict) and raw_ents:
        ent_map = {
            str(k).strip().lower(): {str(e).strip().lower() for e in v if str(e).strip()}
            for k, v in raw_ents.items()
            if isinstance(v, list) and len(v) > 0
        }

    # Fail closed on unassigned entities when room restrictions are active.
    if allowed_areas and norm_ent and not norm_area:
        unassigned_allow = ent_map.get("_unassigned", set())
        if norm_ent in unassigned_allow:
            return True, ""
        union_allowed = set().union(*(ent_map[a] for a in allowed_areas if a in ent_map)) if any(a in ent_map for a in allowed_areas) else set()
        if norm_ent in union_allowed:
            return True, ""
        return False, "Access restricted for unassigned device"

    if norm_ent and ent_map:
        if norm_area and norm_area in ent_map:
            if norm_ent not in ent_map[norm_area]:
                return False, "Access restricted for this device"
        elif not norm_area and allowed_areas:
            union_allowed = set().union(*(ent_map[a] for a in allowed_areas if a in ent_map)) if any(a in ent_map for a in allowed_areas) else set()
            if union_allowed and norm_ent not in union_allowed:
                return False, "Access restricted for this device"
    return True, ""


def _safe_paired_devices_list(data: dict[str, Any]) -> list[dict[str, Any]]:
    raw = data.get("paired_devices") or {}
    if not isinstance(raw, dict):
        return []
    out: list[dict[str, Any]] = []
    for rec in raw.values():
        if not isinstance(rec, dict):
            continue
        out.append(
            {
                "device_id": str(rec.get("device_id") or ""),
                "name": str(rec.get("name") or ""),
                "platform": str(rec.get("platform") or "android"),
                "user_id": str(rec.get("user_id") or ""),
                "has_push": bool(rec.get("push_endpoint")),
                "has_e2e_push": bool(rec.get("push_e2e_key")),
                "paired_at_ms": int(rec.get("paired_at_ms", 0)),
                "last_seen_ms": int(rec.get("last_seen_ms", 0)),
            }
        )
    return out


def _safe_magic_pass_list(data: dict[str, Any]) -> list[dict[str, Any]]:
    from .magic_pass import public_pass_summary

    raw = data.get("magic_passes") or {}
    if not isinstance(raw, dict):
        return []
    return [public_pass_summary(v) for v in raw.values() if isinstance(v, dict)]


def _sanitize_alert_calls_for_non_admin(raw_ac: Any) -> dict[str, Any]:
    src = raw_ac if isinstance(raw_ac, dict) else {}

    def _clean_call(c: Any) -> dict[str, Any]:
        if not isinstance(c, dict):
            return {}
        return {k: v for k, v in c.items() if k not in ("device_ids", "declined_by")}

    return {
        "active": [_clean_call(c) for c in (src.get("active") or []) if isinstance(c, dict)],
        "recent": [_clean_call(c) for c in (src.get("recent") or []) if isinstance(c, dict)],
        "updated_at_ms": int(src.get("updated_at_ms", 0) or 0),
        "trace_latency": bool(src.get("trace_latency", False)),
    }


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
            "attention_dismissals": dict(data.get("attention_dismissals") or {}),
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
        "alert_calls": _sanitize_alert_calls_for_non_admin(data.get("alert_calls")),
        "attention_dismissals": dict(data.get("attention_dismissals") or {}),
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
        if k in (
            "batons", "appliance_claims", "attention_dismissals", "shared_config", "energy_watch", "presence_state",
            "tv_rooms", "tv_sleep_timers", "surplus_arbiter", "pv_health", "timed_commands",
            "load_shedding", "comfort_profiles", "alert_calls",
        )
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
    for key in ("batons", "appliance_claims", "attention_dismissals", "energy_watch", "tv_sleep_timers", "timed_commands"):
        if key in delta:
            out[key] = dict(delta[key] or {})
    if "presence_state" in delta:
        out["presence_state"] = sanitize_presence_state(delta.get("presence_state"), False)
    if "tv_rooms" in delta:
        out["tv_rooms"] = dict(delta.get("tv_rooms") or {"rooms": [], "household_favorites": []})
    if "surplus_arbiter" in delta:
        sa = delta.get("surplus_arbiter") or {}
        out["surplus_arbiter"] = {"config": dict(sa.get("config") or {"enabled": False}), "state": dict(sa.get("state") or {})}
    if "pv_health" in delta:
        out["pv_health"] = {"daily_ratios": [], "state": dict(((delta.get("pv_health") or {}).get("state")) or {})}
    if "load_shedding" in delta:
        ls = delta.get("load_shedding") or {}
        out["load_shedding"] = {"config": {"enabled": bool((ls.get("config") or {}).get("enabled"))}, "holds": dict(ls.get("holds") or {}), "journal": []}
    if "comfort_profiles" in delta:
        out["comfort_profiles"] = list(delta.get("comfort_profiles") or [])
        if "active_comfort_profile" in delta:
            out["active_comfort_profile"] = str(delta.get("active_comfort_profile") or "")
    if "alert_calls" in delta:
        out["alert_calls"] = _sanitize_alert_calls_for_non_admin(delta.get("alert_calls"))
    if "shared_config" in delta:
        raw_cfg = delta.get("shared_config") or {}
        out["shared_config"] = {
            k: v for k, v in raw_cfg.items()
            if k in NON_ADMIN_SHARED_CONFIG_KEYS and not _contains_sensitive_key(v)
        }
    return out
