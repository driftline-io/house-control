"""Portable backup export and atomic validated restore for House Control state."""

from __future__ import annotations

import json
import math
import time
from typing import Any

from .rbac import (
    ALLOWED_SHARED_CONFIG_KEYS,
    _contains_sensitive_key,
    validate_shared_config_patch,
)

MAX_BACKUP_BYTES = 524_288
PORTABLE_BACKUP_SCHEMA = "house_control.backup.v1"
MAX_PROMISES_COUNT = 250
MAX_THERMOSTATS_COUNT = 64
MAX_LIGHT_SCHEDULES_COUNT = 128
MAX_PANELS_COUNT = 32


def export_backup_state(data: dict[str, Any], now_ms: int | None = None) -> dict[str, Any]:
    """Export portable household config & brain rules (excluding secrets & transient runtime)."""
    ts = now_ms if now_ms is not None else int(time.time() * 1000)
    raw_cfg = data.get("shared_config") or {}
    safe_cfg = {
        k: v for k, v in raw_cfg.items()
        if k in ALLOWED_SHARED_CONFIG_KEYS and not _contains_sensitive_key(v)
    }
    panels_pref: dict[str, dict[str, Any]] = {}
    for slug, panel in (data.get("wall_panels") or {}).items():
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
        "promises": list(data.get("promises") or []),
        "thermostats": list(data.get("thermostats") or []),
        "light_schedules": list(data.get("light_schedules") or []),
        "energy_watch": dict(data.get("energy_watch") or {}),
        "wall_panels": panels_pref,
        "presence_config": dict(data.get("presence_config") or {"areas": [], "devices": [], "scanners": {}}),
        "tv_rooms": dict(data.get("tv_rooms") or {"rooms": [], "household_favorites": []}),
    }


def restore_backup_state(state_obj: Any, envelope: Any, now_ms: int | None = None) -> list[str]:
    """Validate and atomically restore a portable `house_control.backup.v1` JSON backup."""
    from .brain import is_valid_entity_id, normalize_thermostat, validate_promise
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

    if "shared_config" in staged:
        state_obj.data["shared_config"] = staged["shared_config"]
    if "promises" in staged:
        state_obj.sync_promises(staged["promises"], now_ms=ts)
    if "thermostats" in staged:
        state_obj.sync_thermostats(staged["thermostats"], now_ms=ts)
    if "light_schedules" in staged:
        state_obj.sync_light_schedules(staged["light_schedules"], now_ms=ts)
    for key in ("energy_watch", "wall_panels", "presence_config", "presence_runtime", "tv_rooms"):
        if key in staged:
            state_obj.data[key] = staged[key]
    state_obj._bump(ts)
    return sorted(dict.fromkeys(changed))
