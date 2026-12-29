"""Unit tests for the append-only SQLite EventLedger and scrubbing."""

from __future__ import annotations

import importlib.util
from pathlib import Path
import sys
import types
import unittest

HC_DIR = Path(__file__).resolve().parents[1] / "custom_components" / "house_control"


def _load_ledger():
    pkg_name = "custom_components.house_control"
    if "custom_components" not in sys.modules:
        pkg_root = types.ModuleType("custom_components")
        pkg_root.__path__ = [str(HC_DIR.parent)]
        sys.modules["custom_components"] = pkg_root
    if pkg_name not in sys.modules:
        pkg = types.ModuleType(pkg_name)
        pkg.__path__ = [str(HC_DIR)]
        sys.modules[pkg_name] = pkg
    full = f"{pkg_name}.ledger"
    if full in sys.modules:
        return sys.modules[full]
    spec = importlib.util.spec_from_file_location(full, HC_DIR / "ledger.py")
    mod = importlib.util.module_from_spec(spec)
    sys.modules[full] = mod
    spec.loader.exec_module(mod)
    return mod


ledger_mod = _load_ledger()


class EventLedgerTests(unittest.TestCase):
    def test_append_query_prune_and_scrub(self):
        led = ledger_mod.EventLedger(":memory:", max_rows=50, max_age_days=7)
        try:
            now = 1_700_000_000_000
            # Too old -> pruned immediately on next append
            led.append("command", "Alex", "light.old", "confirmed", 120, ts_ms=now - 10 * 86_400_000)
            led.append(
                "command",
                "Alex",
                "light.kitchen",
                "confirmed",
                latency_ms=420,
                detail={"note": "Bearer secret123 from 192.168.1.40", "token": "abc"},
                ts_ms=now - 1_000,
            )
            led.append("command", "Sam", "lock.front", "failed", latency_ms=11_500, ts_ms=now)
            rows = led.query(limit=10)
            self.assertEqual(len(rows), 2)
            self.assertEqual(rows[0]["entity_id"], "lock.front")
            self.assertEqual(rows[1]["detail"]["token"], "[redacted]")
            self.assertNotIn("secret123", rows[1]["detail"]["note"])
            self.assertNotIn("192.168.1.40", rows[1]["detail"]["note"])

            summary = led.reliability_summary(now_ms=now)
            self.assertEqual(summary["total"], 2)
            self.assertEqual(summary["verified_10s"], 1)
            self.assertEqual(summary["failed"], 1)
            self.assertAlmostEqual(summary["verified_pct"], 50.0)

            replay = led.export_scrubbed_replay(limit=10)
            self.assertEqual(replay[0]["entity_id"], "light.kitchen")
            self.assertEqual(replay[1]["entity_id"], "lock.front")
        finally:
            led.close()

    def test_max_rows_cap_keeps_newest(self):
        led = ledger_mod.EventLedger(":memory:", max_rows=50, max_age_days=30)
        try:
            now = 1_700_000_000_000
            for idx in range(70):
                led.append("mutation", "system", f"entity.{idx}", "ok", ts_ms=now + idx)
            rows = led.query(limit=200)
            self.assertEqual(len(rows), 50)
            self.assertEqual(rows[0]["entity_id"], "entity.69")
            self.assertEqual(rows[-1]["entity_id"], "entity.20")
        finally:
            led.close()


if __name__ == "__main__":
    unittest.main()
