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
MAX_SHARED_CONFIG_BYTES = 16384
MAX_BATONS_COUNT = 128
MAX_PROMISES_COUNT = 250
MAX_THERMOSTATS_COUNT = 64
MAX_LIGHT_SCHEDULES_COUNT = 128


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


def sanitize_state_for_user(data: dict[str, Any], is_admin: bool) -> dict[str, Any]:
    """Return user-scoped state snapshot: non-admins only see safe config, batons, and claims."""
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
    }


def sanitize_delta_for_user(delta: dict[str, Any], is_admin: bool) -> dict[str, Any] | None:
    """Scope push delta events so non-admins never receive admin-only sections."""
    if is_admin:
        return dict(delta)
    allowed_changed = [
        k for k in (delta.get("changed") or [])
        if k in ("batons", "appliance_claims", "shared_config", "energy_watch")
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
        batons[baton_id] = {
            "id": baton_id,
            "title": title,
            "done_at_ms": ts if done else 0,
            "done_by": actor if done else "",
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
        claims = dict(self.data.get("appliance_claims") or {})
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
        lamps = dict(self.data.get("rescue_lamps") or {})
        if snap is None:
            lamps.pop(entity_id, None)
        else:
            lamps[entity_id] = dict(snap)
        self.data["rescue_lamps"] = lamps
        self._bump(now_ms)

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

        cur = dict(self.data.get("automation_respect") or {})
        if paused:
            cur[rule_key] = create_respect_window(rule_key, rule_title, now_ms=now_ms)
        else:
            cur.pop(rule_key, None)
        self.data["automation_respect"] = cur
        self._bump(now_ms)
        return cur
