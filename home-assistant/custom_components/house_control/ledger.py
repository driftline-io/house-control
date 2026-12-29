"""Bounded append-only SQLite event ledger for receipts, mutations, and replay."""

from __future__ import annotations

import json
from pathlib import Path
import re
import sqlite3
import statistics
import threading
import time
from typing import Any

_SCRUB_RE = re.compile(
    r"(?i)(Bearer\s+[A-Za-z0-9._\-]+|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}|"
    r"\b(?:\d{1,3}\.){3}\d{1,3}\b)"
)
_SENSITIVE_KEYS = frozenset(
    {"password", "token", "secret", "api_key", "apikey", "pin", "authorization", "credential"}
)


def _scrub_value(value: Any) -> Any:
    if isinstance(value, dict):
        return {
            str(k): ("[redacted]" if str(k).lower() in _SENSITIVE_KEYS else _scrub_value(v))
            for k, v in value.items()
        }
    if isinstance(value, list):
        return [_scrub_value(v) for v in value]
    if isinstance(value, str):
        return _SCRUB_RE.sub("[redacted]", value)[:240]
    return value


class EventLedger:
    """Append-only SQLite ledger with bounded row count and age retention."""

    def __init__(
        self,
        db_path: str | Path = ":memory:",
        max_rows: int = 5000,
        max_age_days: int = 30,
    ) -> None:
        self.db_path = str(db_path)
        self.max_rows = max(50, int(max_rows))
        self.max_age_days = max(1, int(max_age_days))
        if self.db_path != ":memory:":
            Path(self.db_path).parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.Lock()
        self._fts_enabled = False
        self._conn = sqlite3.connect(self.db_path, check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._init_schema()

    def _init_schema(self) -> None:
        with self._lock:
            if self.db_path != ":memory:":
                self._conn.execute("PRAGMA journal_mode=WAL")
                self._conn.execute("PRAGMA synchronous=NORMAL")
                self._conn.execute("PRAGMA busy_timeout=5000")
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts_ms INTEGER NOT NULL,
                    kind TEXT NOT NULL,
                    actor TEXT NOT NULL,
                    entity_id TEXT NOT NULL,
                    status TEXT NOT NULL,
                    latency_ms INTEGER,
                    detail_json TEXT NOT NULL,
                    context_id TEXT NOT NULL DEFAULT '',
                    parent_id TEXT NOT NULL DEFAULT ''
                )
                """
            )
            cols = {str(r[1]) for r in self._conn.execute("PRAGMA table_info(events)").fetchall()}
            if "context_id" not in cols:
                self._conn.execute("ALTER TABLE events ADD COLUMN context_id TEXT NOT NULL DEFAULT ''")
            if "parent_id" not in cols:
                self._conn.execute("ALTER TABLE events ADD COLUMN parent_id TEXT NOT NULL DEFAULT ''")
            self._conn.execute("CREATE INDEX IF NOT EXISTS idx_events_ts ON events(ts_ms)")
            self._conn.execute("CREATE INDEX IF NOT EXISTS idx_events_kind ON events(kind)")
            self._conn.execute("CREATE INDEX IF NOT EXISTS idx_events_ctx ON events(context_id)")
            try:
                self._conn.execute(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS events_fts
                    USING fts5(entity_id, actor, kind, status, detail_json, content='events', content_rowid='id')
                    """
                )
                self._fts_enabled = True
            except sqlite3.OperationalError:
                self._fts_enabled = False
            self._conn.commit()

    def append(
        self,
        kind: str,
        actor: str,
        entity_id: str,
        status: str,
        latency_ms: int | None = None,
        detail: dict[str, Any] | None = None,
        ts_ms: int | None = None,
        context_id: str = "",
        parent_id: str = "",
    ) -> int:
        now_ms = int(time.time() * 1000) if ts_ms is None else int(ts_ms)
        safe_detail = json.dumps(_scrub_value(detail or {}), separators=(",", ":"), ensure_ascii=False)[:2048]
        safe_latency = int(latency_ms) if isinstance(latency_ms, (int, float)) and not isinstance(latency_ms, bool) and latency_ms >= 0 else None
        s_kind = str(kind).strip()[:64] or "event"
        s_actor = str(actor).strip()[:64] or "system"
        s_eid = str(entity_id).strip()[:160]
        s_status = str(status).strip()[:32] or "ok"
        s_ctx = str(context_id or "").strip()[:64]
        s_par = str(parent_id or "").strip()[:64]
        with self._lock:
            cur = self._conn.execute(
                """
                INSERT INTO events (ts_ms, kind, actor, entity_id, status, latency_ms, detail_json, context_id, parent_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (now_ms, s_kind, s_actor, s_eid, s_status, safe_latency, safe_detail, s_ctx, s_par),
            )
            row_id = int(cur.lastrowid or 0)
            if self._fts_enabled and row_id > 0:
                self._conn.execute(
                    "INSERT INTO events_fts(rowid, entity_id, actor, kind, status, detail_json) VALUES (?, ?, ?, ?, ?, ?)",
                    (row_id, s_eid, s_actor, s_kind, s_status, safe_detail),
                )
            self._prune(now_ms)
            self._conn.commit()
            return row_id

    def _prune(self, now_ms: int) -> None:
        cutoff_ms = now_ms - self.max_age_days * 86_400_000
        old_rows = self._conn.execute("SELECT id, entity_id, actor, kind, status, detail_json FROM events WHERE ts_ms < ?", (cutoff_ms,)).fetchall()
        if old_rows:
            self._conn.execute("DELETE FROM events WHERE ts_ms < ?", (cutoff_ms,))
            if self._fts_enabled:
                for r in old_rows:
                    self._conn.execute(
                        "INSERT INTO events_fts(events_fts, rowid, entity_id, actor, kind, status, detail_json) VALUES ('delete', ?, ?, ?, ?, ?, ?)",
                        (int(r[0]), r[1], r[2], r[3], r[4], r[5]),
                    )
        count_row = self._conn.execute("SELECT COUNT(*) FROM events").fetchone()
        total = int(count_row[0]) if count_row else 0
        excess = total - self.max_rows
        if excess > 0:
            drop_rows = self._conn.execute(
                "SELECT id, entity_id, actor, kind, status, detail_json FROM events ORDER BY id ASC LIMIT ?",
                (excess,),
            ).fetchall()
            drop_ids = [int(r[0]) for r in drop_rows]
            placeholders = ",".join("?" for _ in drop_ids)
            self._conn.execute(f"DELETE FROM events WHERE id IN ({placeholders})", drop_ids)
            if self._fts_enabled:
                for r in drop_rows:
                    self._conn.execute(
                        "INSERT INTO events_fts(events_fts, rowid, entity_id, actor, kind, status, detail_json) VALUES ('delete', ?, ?, ?, ?, ?, ?)",
                        (int(r[0]), r[1], r[2], r[3], r[4], r[5]),
                    )

    def query(
        self,
        limit: int = 50,
        kind: str | None = None,
        entity_id: str | None = None,
    ) -> list[dict[str, Any]]:
        clamped = max(1, min(200, int(limit)))
        clauses: list[str] = []
        params: list[Any] = []
        if kind:
            clauses.append("kind = ?")
            params.append(str(kind).strip()[:64])
        if entity_id:
            clauses.append("entity_id = ?")
            params.append(str(entity_id).strip()[:160])
        where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
        sql = f"SELECT id, ts_ms, kind, actor, entity_id, status, latency_ms, detail_json FROM events {where} ORDER BY id DESC LIMIT ?"
        params.append(clamped)
        with self._lock:
            rows = self._conn.execute(sql, params).fetchall()
        out: list[dict[str, Any]] = []
        for r in rows:
            try:
                detail = json.loads(r["detail_json"])
            except ValueError:
                detail = {}
            out.append(
                {
                    "id": int(r["id"]),
                    "ts_ms": int(r["ts_ms"]),
                    "kind": str(r["kind"]),
                    "actor": str(r["actor"]),
                    "entity_id": str(r["entity_id"]),
                    "status": str(r["status"]),
                    "latency_ms": r["latency_ms"],
                    "detail": detail,
                }
            )
        return out

    def reliability_summary(
        self,
        window_ms: int = 7 * 86_400_000,
        now_ms: int | None = None,
    ) -> dict[str, Any]:
        ref_ms = int(time.time() * 1000) if now_ms is None else int(now_ms)
        cutoff = ref_ms - max(1_000, int(window_ms))
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT status, latency_ms FROM events
                WHERE ts_ms >= ? AND kind IN ('command', 'receipt', 'sweep', 'mutation')
                """,
                (cutoff,),
            ).fetchall()
        total = len(rows)
        verified_10s = 0
        failed = 0
        latencies: list[int] = []
        for r in rows:
            st = str(r["status"]).lower()
            lat = r["latency_ms"]
            if isinstance(lat, int) and lat >= 0:
                latencies.append(lat)
            if st in ("failed", "error", "timeout", "unconfirmed"):
                failed += 1
            elif st in ("confirmed", "verified", "ok"):
                if lat is None or lat <= 10_000:
                    verified_10s += 1
        verified_pct = round((verified_10s / total) * 100.0, 1) if total > 0 else 0.0
        median_lat = int(statistics.median(latencies)) if latencies else None
        return {
            "total": total,
            "verified_10s": verified_10s,
            "failed": failed,
            "verified_pct": verified_pct,
            "median_latency_ms": median_lat,
        }

    def export_scrubbed_replay(self, limit: int = 200) -> list[dict[str, Any]]:
        rows = self.query(limit=limit)
        rows.reverse()
        return [
            {
                "ts_ms": r["ts_ms"],
                "kind": r["kind"],
                "entity_id": r["entity_id"],
                "status": r["status"],
                "latency_ms": r["latency_ms"],
                "detail": _scrub_value(r["detail"]),
            }
            for r in rows
        ]

    def _row_to_dict(self, r: sqlite3.Row) -> dict[str, Any]:
        try:
            detail = json.loads(r["detail_json"])
        except ValueError:
            detail = {}
        return {
            "id": int(r["id"]),
            "ts_ms": int(r["ts_ms"]),
            "kind": str(r["kind"]),
            "actor": str(r["actor"]),
            "entity_id": str(r["entity_id"]),
            "status": str(r["status"]),
            "latency_ms": r["latency_ms"],
            "detail": detail,
            "context_id": str(r["context_id"]) if "context_id" in r.keys() else "",
            "parent_id": str(r["parent_id"]) if "parent_id" in r.keys() else "",
        }

    def explain_entity(self, entity_id: str, limit: int = 12) -> dict[str, Any]:
        """Return recent events plus walked context.parent_id causal chain (cycle-guarded)."""
        eid = str(entity_id or "").strip()[:160]
        clamped = max(1, min(40, int(limit)))
        with self._lock:
            rows = self._conn.execute(
                "SELECT id, ts_ms, kind, actor, entity_id, status, latency_ms, detail_json, context_id, parent_id "
                "FROM events WHERE entity_id = ? ORDER BY id DESC LIMIT ?",
                (eid, clamped),
            ).fetchall()
            events = [self._row_to_dict(r) for r in rows]
            chain: list[dict[str, Any]] = []
            seen: set[int] = set()
            if events:
                cur = events[0]
                chain.append(cur)
                seen.add(cur["id"])
                for _ in range(6):
                    pid = cur.get("parent_id") or ""
                    if not pid:
                        break
                    prow = self._conn.execute(
                        "SELECT id, ts_ms, kind, actor, entity_id, status, latency_ms, detail_json, context_id, parent_id "
                        "FROM events WHERE context_id = ? ORDER BY id DESC LIMIT 1",
                        (pid,),
                    ).fetchone()
                    if prow is None or int(prow["id"]) in seen:
                        break
                    cur = self._row_to_dict(prow)
                    chain.append(cur)
                    seen.add(cur["id"])
        chain.reverse()
        summary = " → ".join(f"{n['actor'] or n['kind']} ({n['entity_id'] or n['kind']}: {n['status']})" for n in chain) if chain else "No recorded cause chain yet."
        return {"entity_id": eid, "events": events, "causal_chain": chain, "summary": summary}

    def search(self, query: str, limit: int = 30) -> list[dict[str, Any]]:
        """Full-text search (FTS5 when available, safe LIKE fallback)."""
        q_raw = str(query or "").strip()[:100]
        if not q_raw:
            return []
        clamped = max(1, min(100, int(limit)))
        tokens = [tok for tok in re.findall(r"[A-Za-z0-9_.\-]+", q_raw) if tok]
        if not tokens:
            return []
        with self._lock:
            if self._fts_enabled:
                fts_expr = " AND ".join(f'"{t.replace(chr(34), "")}"*' for t in tokens[:6])
                try:
                    rows = self._conn.execute(
                        "SELECT e.id, e.ts_ms, e.kind, e.actor, e.entity_id, e.status, e.latency_ms, e.detail_json, e.context_id, e.parent_id "
                        "FROM events_fts f JOIN events e ON e.id = f.rowid "
                        "WHERE events_fts MATCH ? ORDER BY e.id DESC LIMIT ?",
                        (fts_expr, clamped),
                    ).fetchall()
                    return [self._row_to_dict(r) for r in rows]
                except sqlite3.OperationalError:
                    pass
            like_pat = f"%{tokens[0].lower()}%"
            rows = self._conn.execute(
                "SELECT id, ts_ms, kind, actor, entity_id, status, latency_ms, detail_json, context_id, parent_id "
                "FROM events WHERE lower(entity_id) LIKE ? OR lower(actor) LIKE ? OR lower(detail_json) LIKE ? "
                "ORDER BY id DESC LIMIT ?",
                (like_pat, like_pat, like_pat, clamped),
            ).fetchall()
            return [self._row_to_dict(r) for r in rows]

    def while_you_were_out(self, since_ms: int, limit: int = 40) -> list[dict[str, Any]]:
        """Return chronologically ordered notable events recorded since `since_ms`."""
        clamped = max(1, min(100, int(limit)))
        with self._lock:
            rows = self._conn.execute(
                "SELECT id, ts_ms, kind, actor, entity_id, status, latency_ms, detail_json, context_id, parent_id "
                "FROM events WHERE ts_ms >= ? ORDER BY ts_ms ASC LIMIT ?",
                (int(since_ms), clamped),
            ).fetchall()
            return [self._row_to_dict(r) for r in rows]

    def close(self) -> None:
        with self._lock:
            self._conn.close()
