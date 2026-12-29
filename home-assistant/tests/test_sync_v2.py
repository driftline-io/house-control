"""Unit tests for v2 cross-device baton snooze, comfort profile sync, and climate timed commands."""

from __future__ import annotations

import asyncio
import importlib.util
from pathlib import Path
import sys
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

    const = load("const")
    load("brain")
    ea = load("energy_arbiter")
    store = load("store")
    push_hub = load("push_hub")
    return const, ea, store, push_hub


def _load_ws_module():
    full = "custom_components.house_control.websocket_api"
    if full in sys.modules:
        return sys.modules[full]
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
        spec = importlib.util.spec_from_file_location(full, HC_DIR / "websocket_api.py")
        mod = importlib.util.module_from_spec(spec)
        sys.modules[full] = mod
        spec.loader.exec_module(mod)
        return mod
    finally:
        for k, v in saved.items():
            if v is None:
                sys.modules.pop(k, None)
            else:
                sys.modules[k] = v


const_mod, ea_mod, store_mod, push_hub_mod = _load_modules()
ws_mod = _load_ws_module()


class CrossDeviceSyncV2Tests(unittest.TestCase):
    def test_ack_baton_snooze_clamps_and_sanitizes(self):
        st = store_mod.HouseControlState()
        now = 1_700_000_000_000
        entry = st.ack_baton(
            "window_climate.living",
            "Open window hold",
            True,
            "Sam",
            now_ms=now,
            status="snoozed",
            snooze_until_ms=now + 10 * 86_400_000,
        )
        self.assertEqual(entry["status"], "snoozed")
        self.assertEqual(entry["snooze_until_ms"], now + 86_400_000)

        guest_state = store_mod.sanitize_state_for_user(st.data, is_admin=False)
        self.assertEqual(guest_state["batons"]["window_climate.living"]["status"], "snoozed")

        # Legacy 4-arg call stays backwards compatible
        legacy = st.ack_baton("bin_night", "Put bins out", True, "Alex", now_ms=now + 1000)
        self.assertEqual(legacy["status"], "done")
        self.assertEqual(legacy["snooze_until_ms"], 0)

    def test_set_active_comfort_profile_syncs_and_broadcasts(self):
        st = store_mod.HouseControlState()
        prev_v = st.data["version"]
        active = st.set_active_comfort_profile("  eco  ", "Alex", now_ms=1_700_000_005_000)
        self.assertEqual(active, "eco")
        self.assertGreater(st.data["version"], prev_v)

        for is_admin in (True, False):
            snap = store_mod.sanitize_state_for_user(st.data, is_admin=is_admin)
            self.assertEqual(snap["active_comfort_profile"], "eco")

        ev = push_hub_mod.build_delta_event(st.data, ["comfort_profiles"])
        self.assertEqual(ev["active_comfort_profile"], "eco")
        scoped = store_mod.sanitize_delta_for_user(ev, is_admin=False)
        self.assertIsNotNone(scoped)
        self.assertEqual(scoped["active_comfort_profile"], "eco")

    def test_normalize_timed_command_sanitizes_climate_revert_data(self):
        now = 1_700_000_000_000
        cmd = ea_mod.normalize_timed_command(
            {
                "entity_id": "climate.living_room",
                "duration_sec": 3600,
                "action_service": "set_hvac_mode",
                "revert_service": "set_hvac_mode",
                "revert_data": {"hvac_mode": "COOL", "temperature": 22.5, "extra": "drop"},
            },
            now_ms=now,
            actor="Sam",
        )
        self.assertEqual(cmd["revert_data"], {"hvac_mode": "cool", "temperature": 22.5})

        invalid_mode = ea_mod.normalize_timed_command(
            {
                "entity_id": "climate.bedroom",
                "duration_sec": 1800,
                "revert_data": {"hvac_mode": "turbo_bad", "temperature": float("nan")},
            },
            now_ms=now,
        )
        self.assertNotIn("revert_data", invalid_mode)

        non_climate = ea_mod.normalize_timed_command(
            {
                "entity_id": "light.hall",
                "duration_sec": 300,
                "revert_data": {"hvac_mode": "off", "temperature": 20.0},
            },
            now_ms=now,
        )
        self.assertNotIn("revert_data", non_climate)

    def test_execute_due_timed_command_climate_fallback_and_restore(self):
        calls = []

        class FakeServices:
            def __init__(self, fail_turn_off=False):
                self.fail_turn_off = fail_turn_off

            async def async_call(self, domain, service, data, blocking=False):
                calls.append((domain, service, dict(data)))
                if self.fail_turn_off and domain == "climate" and service == "turn_off":
                    raise RuntimeError("not supported")

        hass_fallback = types.SimpleNamespace(services=FakeServices(fail_turn_off=True))
        asyncio.run(
            ea_mod.execute_due_timed_command(
                hass_fallback,
                {
                    "entity_id": "climate.bedroom",
                    "domain": "climate",
                    "revert_service": "turn_off",
                    "revert_data": {"hvac_mode": "off"},
                },
            )
        )
        self.assertEqual(
            calls,
            [
                ("climate", "turn_off", {"entity_id": "climate.bedroom"}),
                ("climate", "set_hvac_mode", {"entity_id": "climate.bedroom", "hvac_mode": "off"}),
            ],
        )

        calls.clear()
        hass_restore = types.SimpleNamespace(services=FakeServices(fail_turn_off=False))
        asyncio.run(
            ea_mod.execute_due_timed_command(
                hass_restore,
                {
                    "entity_id": "climate.living",
                    "domain": "climate",
                    "revert_service": "set_hvac_mode",
                    "revert_data": {"hvac_mode": "cool", "temperature": 23.0},
                },
            )
        )
        self.assertEqual(
            calls,
            [
                ("climate", "set_hvac_mode", {"entity_id": "climate.living", "hvac_mode": "cool"}),
                ("climate", "set_temperature", {"entity_id": "climate.living", "temperature": 23.0}),
            ],
        )

    def test_ws_timed_command_allows_non_admin_climate_and_blocks_cover_switch(self):
        st = store_mod.HouseControlState()
        saved = []
        notified = []

        async def _save():
            saved.append(True)

        runtime = {
            "state": st,
            "lock": asyncio.Lock(),
            "save": _save,
            "notify": lambda keys: notified.append(list(keys)),
        }
        hass = types.SimpleNamespace(data={const_mod.DOMAIN: runtime})

        class FakeConn:
            def __init__(self, is_admin: bool):
                self.user = types.SimpleNamespace(is_admin=is_admin, name="Sam")
                self.results = []
                self.errors = []

            def send_result(self, mid, payload):
                self.results.append((mid, payload))

            def send_error(self, mid, code, message):
                self.errors.append((mid, code, message))

        member = FakeConn(is_admin=False)
        asyncio.run(
            ws_mod.ws_arm_timed_command(
                hass,
                member,
                {
                    "id": 1,
                    "command": {
                        "entity_id": "climate.living",
                        "duration_sec": 3600,
                        "action_service": "turn_on",
                        "revert_service": "turn_off",
                        "revert_data": {"hvac_mode": "off"},
                    },
                },
            )
        )
        self.assertEqual(len(member.errors), 0)
        self.assertEqual(len(member.results), 1)
        self.assertIn("climate.living", st.data["timed_commands"])

        asyncio.run(
            ws_mod.ws_cancel_timed_command(hass, member, {"id": 2, "entity_id": "climate.living"})
        )
        self.assertEqual(len(member.errors), 0)
        self.assertNotIn("climate.living", st.data["timed_commands"])

        for blocked_eid in ("cover.garage_door", "switch.pool_pump"):
            asyncio.run(
                ws_mod.ws_arm_timed_command(
                    hass,
                    member,
                    {"id": 3, "command": {"entity_id": blocked_eid, "duration_sec": 600}},
                )
            )
            self.assertEqual(member.errors[-1][1], "unauthorized")
            asyncio.run(
                ws_mod.ws_cancel_timed_command(hass, member, {"id": 4, "entity_id": blocked_eid})
            )
            self.assertEqual(member.errors[-1][1], "unauthorized")


if __name__ == "__main__":
    unittest.main()
