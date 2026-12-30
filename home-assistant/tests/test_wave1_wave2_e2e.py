"""Unit & negative security tests for Wave 1 / Wave 2 HA Brain dossier & floorplan sync."""

from __future__ import annotations

import asyncio
import importlib.util
import json
import sys
import types
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / "custom_components" / "house_control"
TOOLS = Path(__file__).resolve().parents[2] / "tools"
if str(TOOLS) not in sys.path:
    sys.path.insert(0, str(TOOLS))

from _ha_stubs import install_ha_stubs  # noqa: E402


def _load_pkg():
    pkg_name = "hc_w12_test_pkg"
    if pkg_name in sys.modules:
        return sys.modules[pkg_name]
    pkg = types.ModuleType(pkg_name)
    pkg.__path__ = [str(ROOT)]
    sys.modules[pkg_name] = pkg
    for mod_name in ("const", "state_tx", "rbac", "store_backup", "store", "ws_common", "ws_dossier_floorplan"):
        spec = importlib.util.spec_from_file_location(f"{pkg_name}.{mod_name}", ROOT / f"{mod_name}.py")
        assert spec and spec.loader
        mod = importlib.util.module_from_spec(spec)
        sys.modules[f"{pkg_name}.{mod_name}"] = mod
        setattr(pkg, mod_name, mod)
        spec.loader.exec_module(mod)
    return pkg


class FakeUser:
    def __init__(self, uid: str, is_admin: bool):
        self.id = uid
        self.name = uid
        self.is_admin = is_admin
        self.is_owner = False


class FakeConn:
    def __init__(self, user: FakeUser):
        self.user = user
        self.results: dict[int, dict] = {}
        self.errors: dict[int, tuple[str, str]] = {}

    def send_result(self, msg_id: int, payload: dict):
        self.results[msg_id] = payload

    def send_error(self, msg_id: int, code: str, message: str):
        self.errors[msg_id] = (code, message)


class FakeState:
    def __init__(self):
        self.data = {"home_dossier": {}, "floorplan_meta": {}, "version": 0}
        self._lock = asyncio.Lock()

    class _Tx:
        def __init__(self, parent, changed):
            self.parent = parent
            self.changed = changed

        async def __aenter__(self):
            await self.parent._lock.acquire()
            return self.parent.data

        async def __aexit__(self, exc_type, exc, tb):
            self.parent._lock.release()
            if exc_type is None:
                self.parent.data["version"] += 1

    def tx(self, changed):
        return self._Tx(self, changed)


class FakeHass:
    def __init__(self, runtime):
        self.data = {"house_control": runtime}


class TestWave1Wave2DossierAndFloorplan(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with install_ha_stubs():
            cls.pkg = _load_pkg()

    def _make_runtime(self):
        return {"state": FakeState()}

    def test_dossier_validation_and_secret_rejection(self):
        mod = self.pkg.ws_dossier_floorplan
        clean, err = mod.validate_dossier_payload({"water_note": "Garage north wall", "breaker_note": "Hall closet"})
        self.assertIsNone(err)
        self.assertEqual(clean["water_note"], "Garage north wall")

        for bad in (
            {"alarm_pin": "1234"},
            {"wifi_password": "secret"},
            {"water_note": "Token: hc1.abc123"},
            {"note": "pin code is 9988"},
        ):
            res, bad_err = mod.validate_dossier_payload(bad)
            self.assertIsNone(res)
            self.assertIsNotNone(bad_err)

        big = {"k": "a" * (mod.MAX_DOSSIER_BYTES + 10)}
        _, big_err = mod.validate_dossier_payload(big)
        self.assertEqual(big_err, "dossier_too_large")

    def test_floorplan_meta_validation(self):
        mod = self.pkg.ws_dossier_floorplan
        ok, err = mod.validate_floorplan_meta({"floors": {"main": {"pins": {"kitchen": {"x": 0.4, "y": 0.6}}}}})
        self.assertIsNone(err)
        self.assertIsNotNone(ok)

        bad, bad_err = mod.validate_floorplan_meta({"floors": {"main": {"pins": {"kitchen": {"x": 1.4, "y": 0.2}}}}})
        self.assertIsNone(bad)
        self.assertEqual(bad_err, "pin_coord_out_of_range")

        bad_bool, bool_err = mod.validate_floorplan_meta({"floors": {"main": {"pins": {"kitchen": {"x": True, "y": 0.2}}}}})
        self.assertIsNone(bad_bool)
        self.assertEqual(bool_err, "pin_coord_out_of_range")

        oversized = {"floors": {"main": {"blob": "z" * (mod.MAX_FLOORPLAN_META_BYTES + 10)}}}
        _, ov_err = mod.validate_floorplan_meta(oversized)
        self.assertEqual(ov_err, "floorplan_meta_too_large")

    def test_ws_dossier_admin_write_and_member_read_only(self):
        mod = self.pkg.ws_dossier_floorplan
        rt = self._make_runtime()
        hass = FakeHass(rt)
        member = FakeConn(FakeUser("member1", is_admin=False))
        admin = FakeConn(FakeUser("admin1", is_admin=True))

        async def _run():
            await mod.ws_save_home_dossier(hass, member, {"id": 1, "dossier": {"water_note": "Blocked"}})
            await mod.ws_save_home_dossier(hass, admin, {"id": 2, "dossier": {"water_note": "Side yard valve"}})
            await mod.ws_get_home_dossier(hass, member, {"id": 3})

        asyncio.run(_run())
        self.assertEqual(member.errors[1][0], "unauthorized")
        self.assertTrue(admin.results[2]["ok"])
        self.assertEqual(member.results[3]["dossier"]["water_note"], "Side yard valve")

    def test_ws_floorplan_admin_write_and_member_read_only(self):
        mod = self.pkg.ws_dossier_floorplan
        rt = self._make_runtime()
        hass = FakeHass(rt)
        member = FakeConn(FakeUser("member1", is_admin=False))
        admin = FakeConn(FakeUser("admin1", is_admin=True))

        payload = {"floors": {"all": {"pins": {"living": {"x": 0.25, "y": 0.75}}}}}

        async def _run():
            await mod.ws_save_floorplan_meta(hass, member, {"id": 1, "meta": payload})
            await mod.ws_save_floorplan_meta(hass, admin, {"id": 2, "meta": payload})
            await mod.ws_get_floorplan_meta(hass, member, {"id": 3})

        asyncio.run(_run())
        self.assertEqual(member.errors[1][0], "unauthorized")
        self.assertTrue(admin.results[2]["ok"])
        self.assertEqual(member.results[3]["meta"]["floors"]["all"]["pins"]["living"]["x"], 0.25)

    def test_sanitize_dossier_strips_legacy_sensitive_entries(self):
        mod = self.pkg.ws_dossier_floorplan
        cleaned = mod.sanitize_dossier_dict(
            {"water_note": "North valve", "alarm_pin": "9999", "notes": "secret: abc", "breaker_note": "Garage"}
        )
        self.assertEqual(cleaned, {"water_note": "North valve", "breaker_note": "Garage"})


if __name__ == "__main__":
    unittest.main()
