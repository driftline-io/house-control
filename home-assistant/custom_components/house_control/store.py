"""Persistent, atomic household state store for House Control."""

from __future__ import annotations

import time
from typing import Any
import uuid

from .const import APPLIANCE_CLAIM_TTL_SEC


def default_state() -> dict[str, Any]:
    return {
        "version": 0,
        "updated_at_ms": 0,
        "shared_config": {},
        "batons": {},
        "appliance_claims": {},
        "promises": [],
        "thermostats": [],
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
        batons[baton_id] = {
            "id": baton_id,
            "title": title,
            "done_at_ms": ts if done else 0,
            "done_by": actor if done else "",
        }
        self.data["batons"] = batons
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
