"""Native Home Assistant Repairs Registry health audit for House Control."""

from __future__ import annotations

import logging
import re
import time
from typing import Any

from .const import DOMAIN

_LOGGER = logging.getLogger(__name__)

_SECRET_TOKEN_RE = re.compile(r"\b(?:Bearer\s+\S+|eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+)", re.IGNORECASE)
_SECRET_KV_RE = re.compile(r"(token|password|secret|api_key|apikey)=[^\s&]+", re.IGNORECASE)
_URL_RE = re.compile(r"https?://\S+", re.IGNORECASE)

STALE_WALL_PANEL_MS = 86_400_000


def redact_repair_text(raw: Any) -> str:
    txt = str(raw or "").strip()
    txt = _SECRET_TOKEN_RE.sub("[redacted]", txt)
    txt = _SECRET_KV_RE.sub(r"\1=[redacted]", txt)
    txt = _URL_RE.sub("[redacted-url]", txt)
    return txt[:160]


def _extract_promise_entities(promise: dict[str, Any]) -> list[str]:
    out: list[str] = []
    cond = str(promise.get("condition_entity") or promise.get("triggerConditionEntity") or "").strip()
    if cond:
        out.append(cond)
    raw_calls = promise.get("calls")
    if isinstance(raw_calls, list) and raw_calls:
        for c in raw_calls:
            if isinstance(c, dict):
                eid = str(c.get("entity_id") or c.get("entityId") or "").strip()
                if eid:
                    out.append(eid)
    else:
        eid = str(promise.get("entity_id") or promise.get("entityId") or "").strip()
        if eid:
            out.append(eid)
    return out


def find_repair_issues(
    state_data: dict[str, Any],
    entity_ids: set[str],
    area_ids: set[str] | None = None,
    now_ms: int | None = None,
) -> list[dict[str, Any]]:
    """Audit stored House Control config & telemetry against live HA registries without polling."""
    ts = int(now_ms if now_ms is not None else time.time() * 1000)
    issues: list[dict[str, Any]] = []
    seen_ids: set[str] = set()

    def _add_issue(
        issue_id: str,
        translation_key: str,
        severity: str,
        placeholders: dict[str, str],
        summary: str,
    ) -> None:
        clean_id = re.sub(r"[^a-zA-Z0-9_:-]+", "_", issue_id)[:120]
        if clean_id in seen_ids:
            return
        seen_ids.add(clean_id)
        issues.append(
            {
                "issue_id": clean_id,
                "translation_key": translation_key,
                "severity": severity,
                "placeholders": {k: redact_repair_text(v) for k, v in placeholders.items()},
                "summary": redact_repair_text(summary),
            }
        )

    # 1. Scheduled one-off promises referencing deleted entities
    for p in state_data.get("promises") or []:
        if not isinstance(p, dict):
            continue
        pid = str(p.get("id") or "promise")
        title = str(p.get("title") or p.get("label") or pid)
        for eid in _extract_promise_entities(p):
            if eid not in entity_ids:
                _add_issue(
                    f"missing_promise_{pid}_{eid}",
                    "missing_entity_ref",
                    "warning",
                    {"feature": f"Promise '{title}'", "entity_id": eid},
                    f"Promise '{title}' references missing entity {eid}",
                )

    # 2. Virtual thermostats referencing deleted switch or temperature sensor
    for vt in state_data.get("thermostats") or []:
        if not isinstance(vt, dict) or not vt.get("enabled", True):
            continue
        name = str(vt.get("name") or vt.get("id") or "Virtual Thermostat")
        for key in ("switch_entity_id", "switchEntityId", "temp_sensor_entity_id", "tempSensorEntityId"):
            eid = str(vt.get(key) or "").strip()
            if eid and eid not in entity_ids:
                _add_issue(
                    f"missing_thermostat_{name}_{eid}",
                    "missing_entity_ref",
                    "error" if "switch" in key else "warning",
                    {"feature": f"Thermostat '{name}'", "entity_id": eid},
                    f"Thermostat '{name}' references missing entity {eid}",
                )

    # 3. Light schedules targeting explicit missing entities
    for sched in state_data.get("light_schedules") or []:
        if not isinstance(sched, dict) or not sched.get("enabled", True):
            continue
        name = str(sched.get("name") or sched.get("id") or "Light Schedule")
        for eid in sched.get("entity_ids") or sched.get("target_entities") or sched.get("targetEntities") or []:
            clean = str(eid or "").strip()
            if clean and clean not in entity_ids:
                _add_issue(
                    f"missing_schedule_{name}_{clean}",
                    "missing_entity_ref",
                    "warning",
                    {"feature": f"Light Schedule '{name}'", "entity_id": clean},
                    f"Light Schedule '{name}' references missing entity {clean}",
                )

    # 4. Energy Watch configured meters
    ew = state_data.get("energy_watch") or {}
    if isinstance(ew, dict):
        for key in ("spot_sensor", "gas_sensor", "price_entity_id", "gas_sensor_entity_id", "total_power_entity_id", "export_price_entity_id"):
            eid = str(ew.get(key) or "").strip()
            if eid and eid not in entity_ids:
                _add_issue(
                    f"missing_energy_{key}_{eid}",
                    "missing_entity_ref",
                    "warning",
                    {"feature": "Energy Watch", "entity_id": eid},
                    f"Energy Watch slot {key} references missing entity {eid}",
                )
        for eid in ew.get("phase_entities") or []:
            clean = str(eid or "").strip()
            if clean and clean not in entity_ids:
                _add_issue(
                    f"missing_energy_phase_{clean}",
                    "missing_entity_ref",
                    "warning",
                    {"feature": "Energy Watch", "entity_id": clean},
                    f"Energy Watch phase sensor references missing entity {clean}",
                )

    # 5. Presence fusion area configs & tracked BLE sensors
    pcfg = state_data.get("presence_config") or {}
    if isinstance(pcfg, dict):
        for area in pcfg.get("areas") or []:
            if not isinstance(area, dict):
                continue
            aid = str(area.get("area_id") or "").strip()
            aname = str(area.get("area_name") or aid or "Area")
            if aid and area_ids is not None and aid not in area_ids:
                _add_issue(
                    f"missing_presence_area_{aid}",
                    "presence_config",
                    "warning",
                    {"area": aname, "detail": f"Home Assistant area '{aid}' no longer exists"},
                    f"Presence area '{aname}' ({aid}) was removed from Home Assistant",
                )
            for eid in area.get("sensor_entity_ids") or []:
                clean = str(eid or "").strip()
                if clean and clean not in entity_ids:
                    _add_issue(
                        f"missing_presence_sensor_{aid}_{clean}",
                        "missing_entity_ref",
                        "warning",
                        {"feature": f"Presence Area '{aname}'", "entity_id": clean},
                        f"Presence area '{aname}' sensor {clean} is missing",
                    )

    # 6. Stale wall panels unseen > 24h
    panels = state_data.get("wall_panels") or {}
    if isinstance(panels, dict):
        for slug, p in panels.items():
            if not isinstance(p, dict):
                continue
            upd = int(p.get("updated_at_ms") or 0)
            if upd > 0 and (ts - upd) > STALE_WALL_PANEL_MS:
                hrs = max(24, int((ts - upd) // 3_600_000))
                pname = str(p.get("name") or slug)
                _add_issue(
                    f"stale_wall_panel_{slug}",
                    "stale_wall_panel",
                    "warning",
                    {"panel": pname, "hours": str(hrs)},
                    f"Wall panel '{pname}' has not reported telemetry for {hrs}h",
                )

    # 7. TV room configured entities referencing deleted entities
    tv_cfg = state_data.get("tv_rooms") or {}
    if isinstance(tv_cfg, dict):
        for r in tv_cfg.get("rooms") or []:
            if not isinstance(r, dict):
                continue
            rname = str(r.get("name") or r.get("room_id") or "TV Room")
            for k in ("tv_entity", "streamer_media", "streamer_remote", "audio_entity"):
                eid = str(r.get(k) or "").strip()
                if eid and eid not in entity_ids:
                    _add_issue(
                        f"missing_tv_room_{r.get('room_id')}_{k}_{eid}",
                        "missing_entity_ref",
                        "warning",
                        {"feature": f"TV Room '{rname}'", "entity_id": eid},
                        f"TV Room '{rname}' ({k}) references missing entity {eid}",
                    )

    return issues


async def async_sync_repairs(
    hass: Any,
    state_data: dict[str, Any],
    now_ms: int | None = None,
) -> list[dict[str, Any]]:
    """Reconcile active House Control health issues into HA native Repairs Registry."""
    entity_ids = {st.entity_id for st in hass.states.async_all()}
    area_ids: set[str] | None = None
    try:
        from homeassistant.helpers import area_registry as ar

        area_ids = {a.id for a in ar.async_get(hass).async_list_areas()}
    except Exception:
        area_ids = None

    issues = find_repair_issues(state_data, entity_ids, area_ids=area_ids, now_ms=now_ms)
    try:
        from homeassistant.helpers import issue_registry as ir
    except ImportError:
        return issues

    runtime = (hass.data or {}).get(DOMAIN) if hasattr(hass, "data") else None
    prev_ids: set[str] = set(runtime.get("repair_issue_ids", set())) if isinstance(runtime, dict) else set()
    next_ids: set[str] = set()

    sev_map = {
        "warning": getattr(ir.IssueSeverity, "WARNING", "warning"),
        "error": getattr(ir.IssueSeverity, "ERROR", "error"),
    }

    for item in issues:
        iid = item["issue_id"]
        next_ids.add(iid)
        ir.async_create_issue(
            hass,
            DOMAIN,
            iid,
            is_fixable=False,
            is_persistent=False,
            severity=sev_map.get(item["severity"], sev_map["warning"]),
            translation_key=item["translation_key"],
            translation_placeholders=item["placeholders"],
        )

    for stale_id in prev_ids - next_ids:
        ir.async_delete_issue(hass, DOMAIN, stale_id)

    if isinstance(runtime, dict):
        runtime["repair_issue_ids"] = next_ids
    return issues
