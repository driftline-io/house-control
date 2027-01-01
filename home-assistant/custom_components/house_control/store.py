"""Persistent, atomic household state store for House Control."""

from __future__ import annotations

import secrets as _secrets
import time
from typing import Any
import uuid

from .const import APPLIANCE_CLAIM_TTL_SEC
from .rbac import (  # noqa: F401 - re-exported for backward compatibility
    ALLOWED_SHARED_CONFIG_KEYS,
    MAX_SHARED_CONFIG_BYTES,
    MAX_SHARED_CONFIG_KEYS,
    NON_ADMIN_SHARED_CONFIG_KEYS,
    _SENSITIVE_KEY_TOKENS,
    _contains_sensitive_key,
    _safe_magic_pass_list,
    _safe_paired_devices_list,
    is_user_allowed,
    sanitize_delta_for_user,
    sanitize_presence_state,
    sanitize_state_for_user,
    validate_shared_config_patch,
)
from .store_backup import (  # noqa: F401 - re-exported for backward compatibility
    MAX_BACKUP_BYTES,
    MAX_LIGHT_SCHEDULES_COUNT,
    MAX_PANELS_COUNT,
    MAX_PROMISES_COUNT,
    MAX_THERMOSTATS_COUNT,
    PORTABLE_BACKUP_SCHEMA,
    export_backup_state,
    restore_backup_state,
)

MAX_BATONS_COUNT = 128
MAX_APPLIANCE_CLAIMS_COUNT = 128
MAX_RESCUE_LAMPS_COUNT = 128
MAX_AUTOMATION_RESPECT_COUNT = 128
RESCUE_SNAPSHOT_TTL_MS = 3_600_000
MAX_PRESENCE_AREAS = 64
MAX_PRESENCE_DEVICES = 64
MAX_TIMED_COMMANDS_COUNT = 128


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
        "paired_devices": {}, "paired_devices_pending": {},
        "revoked_device_ids": [], "home_dossier": {}, "floorplan_meta": {}, "attention_dismissals": {},
    }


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
        clean_snooze = max(0, min(int(snooze_until_ms or 0), ts + 86_400_000)) if clean_status == "snoozed" else 0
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

    def claim_appliance(self, entity_id: str, appliance_name: str, actor: str, now_ms: int | None = None) -> dict[str, Any]:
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
        kept = {k: v for k, v in claims.items() if (ts - int(v.get("claimed_at_ms", 0))) <= ttl_ms}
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
        self.data["thermostats"] = [dict(vt) for vt in thermostats]
        self._bump(now_ms)
        return self.data["thermostats"]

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

        self.data["kept_quiet"] = append_kept_quiet(list(self.data.get("kept_quiet") or []), entry)
        self._bump(now_ms)
        return self.data["kept_quiet"]

    def set_automation_respect(self, rule_key: str, rule_title: str, paused: bool, now_ms: int | None = None) -> dict[str, Any]:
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

    def report_panel_state(self, raw: dict[str, Any], now_ms: int | None = None) -> dict[str, Any]:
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

    def set_panel_option(self, slug: str, option: str, value: bool, now_ms: int | None = None) -> dict[str, Any]:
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

    def ingest_sentinel_incidents(self, incoming: list[dict[str, Any]], now_ms: int | None = None) -> list[dict[str, Any]]:
        from .sentinel import upsert_sentinel_incidents

        self.data["sentinel_incidents"] = upsert_sentinel_incidents(list(self.data.get("sentinel_incidents") or []), incoming)
        self._bump(now_ms)
        return self.data["sentinel_incidents"]

    def ack_sentinel_incident(self, incident_id: str = "", dismiss: bool = False, clear_resolved: bool = False, now_ms: int | None = None) -> list[dict[str, Any]]:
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
        self._bump(now_ms)
        return cur

    def export_backup(self, now_ms: int | None = None) -> dict[str, Any]:
        return export_backup_state(self.data, now_ms=now_ms)

    def restore_backup(self, envelope: Any, now_ms: int | None = None) -> list[str]:
        return restore_backup_state(self, envelope, now_ms=now_ms)

    def configure_presence(self, raw_cfg: Any, now_ms: int | None = None) -> dict[str, Any]:
        from .presence import normalize_presence_config

        cfg = normalize_presence_config(raw_cfg)
        self.data["presence_config"] = cfg
        self._bump(now_ms)
        return cfg

    def record_presence_spot(self, area_id: str, readings: dict[str, float], spot_index: int | None = None, now_ms: int | None = None) -> dict[str, Any]:
        from .presence import MAX_SPOTS_PER_AREA

        cfg = dict(self.data.get("presence_config") or {"areas": [], "devices": [], "scanners": {}})
        areas = [dict(a) for a in (cfg.get("areas") or [])]
        clean_spot = {str(k).strip()[:80]: max(-110.0, min(-20.0, float(v))) for k, v in (readings or {}).items() if str(k).strip()}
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
        self._bump(now_ms)
        return target

    def ingest_ble_sightings(self, sightings: list[dict[str, Any]], ha_states: dict[str, dict[str, Any]], own_entity_ids: set[str] | None = None, now_ms: int | None = None) -> tuple[dict[str, Any], list[dict[str, Any]]]:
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

        cfg = normalize_tv_rooms_config(raw_cfg)
        self.data["tv_rooms"] = cfg
        self._bump(now_ms)
        return cfg

    def arm_tv_sleep_timer(self, room_id: str, minutes: int, actor: str = "Family", now_ms: int | None = None) -> dict[str, Any]:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        mins = max(1, min(240, int(minutes)))
        timers = dict(self.data.get("tv_sleep_timers") or {})
        entry = {"room_id": room_id, "fire_at_ms": ts + mins * 60_000, "minutes": mins, "actor": str(actor or "Family")[:64]}
        timers[room_id] = entry
        self.data["tv_sleep_timers"] = timers
        self._bump(ts)
        return entry

    def clear_tv_sleep_timer(self, room_id: str, now_ms: int | None = None) -> bool:
        timers = dict(self.data.get("tv_sleep_timers") or {})
        if room_id not in timers:
            return False
        timers.pop(room_id, None)
        self.data["tv_sleep_timers"] = timers
        self._bump(now_ms)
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

        cur = dict(self.data.get("surplus_arbiter") or {"config": {}, "state": {}})
        cur["config"] = normalize_arbiter_config(raw_cfg)
        self.data["surplus_arbiter"] = cur
        self._bump(now_ms)
        return cur

    def record_pv_day(self, day_entry: dict[str, Any], now_ms: int | None = None) -> dict[str, Any]:
        from .energy_arbiter import evaluate_pv_health, normalize_pv_day

        normalized = normalize_pv_day(day_entry)
        cur = dict(self.data.get("pv_health") or {"daily_ratios": [], "state": {}})
        ratios = [r for r in (cur.get("daily_ratios") or []) if r.get("date_iso") != normalized["date_iso"]]
        ratios.append(normalized)
        ratios = sorted(ratios, key=lambda d: str(d.get("date_iso", "")))[-500:]
        prev_st = dict(cur.get("state") or {})
        cur = {"daily_ratios": ratios, "state": evaluate_pv_health(ratios, prev_st.get("capacity_reset_date"), prev_st)}
        self.data["pv_health"] = cur
        self._bump(now_ms)
        return cur

    def reset_pv_baseline(self, reset_date_iso: str, now_ms: int | None = None) -> dict[str, Any]:
        from .energy_arbiter import evaluate_pv_health

        cur = dict(self.data.get("pv_health") or {"daily_ratios": [], "state": {}})
        cur["state"] = evaluate_pv_health(list(cur.get("daily_ratios") or []), str(reset_date_iso)[:10], dict(cur.get("state") or {}))
        self.data["pv_health"] = cur
        self._bump(now_ms)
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
        clean_eid = str(entity_id or "").strip().lower()
        cmds = dict(self.data.get("timed_commands") or {})
        if clean_eid not in cmds:
            return False
        cmds.pop(clean_eid, None)
        self.data["timed_commands"] = cmds
        self._bump(now_ms)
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

        cur = dict(self.data.get("load_shedding") or {"config": {}, "holds": {}, "journal": []})
        cur["config"] = normalize_load_shedding_config(raw_cfg)
        self.data["load_shedding"] = cur
        self._bump(now_ms)
        return cur

    def configure_comfort_profiles(self, raw_profiles: list[dict[str, Any]], now_ms: int | None = None) -> list[dict[str, Any]]:
        cleaned = [dict(p) for p in (raw_profiles or [])[:16] if isinstance(p, dict) and p.get("id")]
        self.data["comfort_profiles"] = cleaned
        self._bump(now_ms)
        return cleaned

    def set_active_comfort_profile(self, profile_id: str, actor: str, now_ms: int | None = None) -> str:
        cleaned = str(profile_id or "").strip()[:64]
        self.data["active_comfort_profile"] = cleaned
        self._bump(now_ms)
        return cleaned

    def ensure_magic_pass_secret(self) -> str:
        cur = str(self.data.get("magic_pass_secret_hex") or "").strip()
        if len(cur) < 64:
            cur = _secrets.token_hex(32)
            self.data["magic_pass_secret_hex"] = cur
        return cur

    def issue_magic_pass(self, raw_spec: dict[str, Any], now_ms: int | None = None) -> tuple[dict[str, Any], str]:
        from .magic_pass import MAX_MAGIC_PASSES, issue_magic_pass as _issue

        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        record, token = _issue(self.ensure_magic_pass_secret(), raw_spec, now_ms=ts)
        passes = dict(self.data.get("magic_passes") or {})
        if len(passes) >= MAX_MAGIC_PASSES:
            victim = min(passes.keys(), key=lambda k: int((passes[k] or {}).get("created_at_ms", 0)))
            passes.pop(victim, None)
        passes[record["pass_id"]] = record
        self.data["magic_passes"] = passes
        self._bump(ts)
        return record, token

    def revoke_magic_pass(self, pass_id: str, now_ms: int | None = None) -> bool:
        passes = dict(self.data.get("magic_passes") or {})
        rec = passes.get(str(pass_id).strip())
        if not isinstance(rec, dict):
            return False
        updated = dict(rec)
        updated["revoked"] = True
        passes[updated["pass_id"]] = updated
        self.data["magic_passes"] = passes
        self._bump(now_ms)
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
