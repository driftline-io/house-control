"""Unit tests for Wave 0 HA Brain hardening: SQLite WAL ledger, rate limiting, and server-side RBAC."""

from __future__ import annotations

import asyncio
from concurrent.futures import ThreadPoolExecutor
import importlib.util
from pathlib import Path
import sqlite3
import sys
import tempfile
import types
import unittest

HC_DIR = Path(__file__).resolve().parents[1] / "custom_components" / "house_control"


def _load_modules():
    pkg_name = "custom_components.house_control"
    if "custom_components" not in sys.modules:
        pkg_root = types.ModuleType("custom_components")
        pkg_root.__path__ = [str(HC_DIR.parent)]
        sys.modules["custom_components"] = pkg_root
    if pkg_name not in sys.modules:
        pkg = types.ModuleType(pkg_name)
        pkg.__path__ = [str(HC_DIR)]
        sys.modules[pkg_name] = pkg

    def load(name: str):
        full = f"{pkg_name}.{name}"
        if full in sys.modules:
            return sys.modules[full]
        spec = importlib.util.spec_from_file_location(full, HC_DIR / f"{name}.py")
        mod = importlib.util.module_from_spec(spec)
        sys.modules[full] = mod
        spec.loader.exec_module(mod)
        return mod

    load("const")
    load("brain")
    load("energy_arbiter")
    load("light_schedules")
    load("tv_rooms")
    store = load("store")
    ledger = load("ledger")

    ws_full = f"{pkg_name}.websocket_api"
    if ws_full in sys.modules:
        ws = sys.modules[ws_full]
    else:
        ha_mod = types.ModuleType("homeassistant")
        ha_comp = types.ModuleType("homeassistant.components")
        ha_ws = types.ModuleType("homeassistant.components.websocket_api")
        ha_ws.websocket_command = lambda _schema: (lambda fn: fn)
        ha_ws.require_admin = lambda fn: fn
        ha_ws.async_response = lambda fn: fn
        ha_ws.async_register_command = lambda *_a, **_kw: None
        ha_ws.event_message = lambda sid, payload: {"id": sid, "type": "event", "event": payload}
        ha_ws.ActiveConnection = object
        ha_core = types.ModuleType("homeassistant.core")
        ha_core.HomeAssistant = object
        ha_core.callback = lambda fn: fn
        vol_mod = types.ModuleType("voluptuous")
        vol_mod.Required = lambda k, **_kw: k
        vol_mod.Optional = lambda k, **_kw: k
        vol_mod.Any = lambda *a: a
        keys = (
            "homeassistant",
            "homeassistant.components",
            "homeassistant.components.websocket_api",
            "homeassistant.core",
            "voluptuous",
        )
        saved = {k: sys.modules.get(k) for k in keys}
        try:
            sys.modules["homeassistant"] = ha_mod
            sys.modules["homeassistant.components"] = ha_comp
            sys.modules["homeassistant.components.websocket_api"] = ha_ws
            sys.modules["homeassistant.core"] = ha_core
            sys.modules["voluptuous"] = vol_mod
            spec = importlib.util.spec_from_file_location(ws_full, HC_DIR / "websocket_api.py")
            ws = importlib.util.module_from_spec(spec)
            sys.modules[ws_full] = ws
            spec.loader.exec_module(ws)
        finally:
            for k, old in saved.items():
                if old is None:
                    sys.modules.pop(k, None)
                else:
                    sys.modules[k] = old
    return store, ledger, ws


store_mod, ledger_mod, ws_mod = _load_modules()


class _FakeConn:
    def __init__(self, user_id: str, name: str, is_admin: bool):
        self.user = types.SimpleNamespace(id=user_id, name=name, is_admin=is_admin)
        self.results: list[tuple[int, dict]] = []
        self.errors: list[tuple[int, str, str]] = []

    def send_result(self, msg_id: int, payload: dict) -> None:
        self.results.append((msg_id, payload))

    def send_error(self, msg_id: int, code: str, message: str) -> None:
        self.errors.append((msg_id, code, message))


class _FakeHass:
    def __init__(self, runtime: dict):
        self.data = {"house_control": runtime}
        self.states = types.SimpleNamespace(get=lambda _eid: None, async_all=lambda: [])
        self.services = types.SimpleNamespace(async_call=self._noop_call)

    async def _noop_call(self, *_args, **_kwargs) -> None:
        return None

    async def async_add_executor_job(self, func, *args):
        return await asyncio.to_thread(func, *args)


class Wave0HardeningTests(unittest.TestCase):
    def _make_runtime(self, ledger_obj=None):
        st = store_mod.HouseControlState({})

        async def _save() -> None:
            return None

        return {
            "state": st,
            "lock": asyncio.Lock(),
            "save": _save,
            "notify": lambda _keys: None,
            "ledger": ledger_obj,
        }

    def test_event_ledger_wal_mode_and_thread_safety(self):
        with tempfile.TemporaryDirectory() as tmp:
            db_path = Path(tmp) / "ledger.db"
            led = ledger_mod.EventLedger(db_path, max_rows=200, max_age_days=7)
            try:
                conn = sqlite3.connect(db_path)
                mode = conn.execute("PRAGMA journal_mode").fetchone()[0]
                conn.close()
                self.assertEqual(str(mode).lower(), "wal")

                def _worker(idx: int) -> None:
                    for j in range(10):
                        led.append("receipt", f"u{idx}", f"light.r{j}", "confirmed", latency_ms=100 + j)
                    _ = led.query(limit=5)

                with ThreadPoolExecutor(max_workers=4) as pool:
                    list(pool.map(_worker, range(4)))
                self.assertEqual(len(led.query(limit=100)), 40)
            finally:
                led.close()

    def test_ws_record_receipt_validates_kind_and_rate_limits(self):
        led = ledger_mod.EventLedger(":memory:", max_rows=100, max_age_days=7)
        try:
            rt = self._make_runtime(led)
            hass = _FakeHass(rt)
            member = _FakeConn("u-member", "Sam", False)
            admin = _FakeConn("u-admin", "Admin", True)

            async def _run():
                await ws_mod.ws_record_receipt(
                    hass, member, {"id": 1, "kind": "mutation", "entity_id": "light.k", "status": "ok"}
                )
                self.assertEqual(member.errors[-1][1], "unauthorized")

                await ws_mod.ws_record_receipt(
                    hass, admin, {"id": 2, "kind": "mutation", "entity_id": "light.k", "status": "ok"}
                )
                self.assertTrue(admin.results[-1][1]["ok"])

                for idx in range(30):
                    await ws_mod.ws_record_receipt(
                        hass, member, {"id": 10 + idx, "kind": "receipt", "entity_id": "light.k", "status": "confirmed"}
                    )
                self.assertEqual(len(member.results), 30)
                await ws_mod.ws_record_receipt(
                    hass, member, {"id": 99, "kind": "receipt", "entity_id": "light.k", "status": "confirmed"}
                )
                self.assertEqual(member.errors[-1][1], "rate_limited")

                await ws_mod.ws_get_ledger(hass, member, {"id": 100})
                self.assertEqual(member.errors[-1][1], "unauthorized")
                await ws_mod.ws_get_ledger(hass, admin, {"id": 101, "limit": 5})
                self.assertGreaterEqual(len(admin.results[-1][1]["events"]), 1)

            asyncio.run(_run())
        finally:
            led.close()

    def test_store_and_ws_enforce_user_access_policy_rbac(self):
        rt = self._make_runtime()
        st = rt["state"]
        st.update_shared_config(
            {
                "home_name": "Oakridge",
                "user_access_policies": [
                    {
                        "userId": "guest-1",
                        "enabled": True,
                        "allowedAreaIds": ["living"],
                        "allowedEntitiesByArea": {"living": ["climate.living"]},
                        "allowedSubViews": ["media", "climate"],
                        "expiresAtMs": 0,
                    },
                    {
                        "userId": "expired-1",
                        "enabled": True,
                        "expiresAtMs": 1_000,
                    },
                ],
            }
        )
        st.data["tv_rooms"] = {
            "rooms": [
                {"room_id": "living_tv", "name": "Living TV", "area_id": "living"},
                {"room_id": "master_tv", "name": "Master TV", "area_id": "master"},
            ],
            "household_favorites": [],
        }

        # Non-admin state snapshots must never expose user_access_policies.
        non_admin_snap = store_mod.sanitize_state_for_user(st.data, is_admin=False)
        self.assertNotIn("user_access_policies", non_admin_snap["shared_config"])
        admin_snap = store_mod.sanitize_state_for_user(st.data, is_admin=True)
        self.assertIn("user_access_policies", admin_snap["shared_config"])

        self.assertEqual(store_mod.is_user_allowed(st.data, "expired-1", False, area_id="living", now_ms=2_000), (False, "Access pass expired"))
        self.assertEqual(store_mod.is_user_allowed(st.data, "guest-1", False, area_id="master", sub_view="media")[0], False)
        self.assertEqual(store_mod.is_user_allowed(st.data, "guest-1", False, area_id="living", entity_id="climate.other", sub_view="climate")[0], False)
        self.assertEqual(store_mod.is_user_allowed(st.data, "guest-1", False, area_id="living", entity_id="climate.living", sub_view="climate")[0], True)
        self.assertEqual(store_mod.is_user_allowed(st.data, "guest-1", False, sub_view="lights")[0], False)
        self.assertEqual(store_mod.is_user_allowed(st.data, "expired-1", True, area_id="master", now_ms=2_000)[0], True)

        hass = _FakeHass(rt)
        guest = _FakeConn("guest-1", "Guest", False)
        expired = _FakeConn("expired-1", "Expired", False)

        async def _run():
            await ws_mod.ws_tv_command(hass, guest, {"id": 1, "room_id": "master_tv", "action": "key", "param": "home"})
            self.assertEqual(guest.errors[-1][1], "unauthorized")
            await ws_mod.ws_tv_command(hass, expired, {"id": 2, "room_id": "living_tv", "action": "key", "param": "home"})
            self.assertEqual(expired.errors[-1][1], "unauthorized")
            await ws_mod.ws_arm_timed_command(
                hass,
                guest,
                {"id": 3, "command": {"entity_id": "light.living", "duration_min": 10, "revert_service": "turn_off"}},
            )
            self.assertEqual(guest.errors[-1][1], "unauthorized")
            await ws_mod.ws_set_active_comfort_profile(hass, guest, {"id": 4, "profile_id": "eco"})
            self.assertEqual(guest.errors[-1][1], "unauthorized")

        asyncio.run(_run())


if __name__ == "__main__":
    unittest.main()
