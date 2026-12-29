"""Bounded append-only SQLite event ledger for receipts, mutations, and replay."""

from __future__ import annotations

import json
from pathlib import Path
import re
import sqlite3
import statistics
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
        self._conn = sqlite3.connect(self.db_path, check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._init_schema()

    def _init_schema(self) -> None:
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
                detail_json TEXT NOT NULL
            )
            """
        )
        self._conn.execute("CREATE INDEX IF NOT EXISTS idx_events_ts ON events(ts_ms)")
        self._conn.execute("CREATE INDEX IF NOT EXISTS idx_events_kind ON events(kind)")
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
    ) -> int:
        now_ms = int(time.time() * 1000) if ts_ms is None else int(ts_ms)
        safe_detail = json.dumps(_scrub_value(detail or {}), separators=(",", ":"), ensure_ascii=False)[:2048]
        safe_latency = int(latency_ms) if isinstance(latency_ms, (int, float)) and not isinstance(latency_ms, bool) and latency_ms >= 0 else None
        cur = self._conn.execute(
            """
            INSERT INTO events (ts_ms, kind, actor, entity_id, status, latency_ms, detail_json)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            (
                now_ms,
                str(kind).strip()[:64] or "event",
                str(actor).strip()[:64] or "system",
                str(entity_id).strip()[:160],
                str(status).strip()[:32] or "ok",
                safe_latency,
                safe_detail,
            ),
        )
        self._prune(now_ms)
        self._conn.commit()
        return int(cur.lastrowid or 0)

    def _prune(self, now_ms: int) -> None:
        cutoff_ms = now_ms - self.max_age_days * 86_400_000
        self._conn.execute("DELETE FROM events WHERE ts_ms < ?", (cutoff_ms,))
        count_row = self._conn.execute("SELECT COUNT(*) FROM events").fetchone()
        total = int(count_row[0]) if count_row else 0
        excess = total - self.max_rows
        if excess > 0:
            self._conn.execute(
                "DELETE FROM events WHERE id IN (SELECT id FROM events ORDER BY id ASC LIMIT ?)",
                (excess,),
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

    def close(self) -> None:
        self._conn.close()
