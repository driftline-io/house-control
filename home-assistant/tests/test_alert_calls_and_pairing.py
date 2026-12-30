"""Unit tests for alert calls (#1–#3, #5) and one-time 10-minute QR device pairing (#4)."""

from __future__ import annotations

import asyncio
import importlib.util
from pathlib import Path
import sys
import types
import unittest

ROOT = Path(__file__).resolve().parent.parent / "custom_components" / "house_control"


def _install_ha_stubs() -> None:
    if "homeassistant" not in sys.modules:
        sys.modules["homeassistant"] = types.ModuleType("homeassistant")
    core = types.ModuleType("homeassistant.core")
    core.HomeAssistant = object
    sys.modules["homeassistant.core"] = core

    auth_mod = types.ModuleType("homeassistant.auth")
    auth_models = types.ModuleType("homeassistant.auth.models")
    auth_models.TOKEN_TYPE_LONG_LIVED_ACCESS_TOKEN = "long_lived_access_token"
    sys.modules["homeassistant.auth"] = auth_mod
    sys.modules["homeassistant.auth.models"] = auth_models

    util_mod = types.ModuleType("homeassistant.util")
    dt_mod = types.ModuleType("homeassistant.util.dt")
    import datetime as _dt
    dt_mod.now = lambda: _dt.datetime.now(_dt.timezone.utc)
    dt_mod.utcnow = lambda: _dt.datetime.now(_dt.timezone.utc)
    util_mod.dt = dt_mod
    sys.modules["homeassistant.util"] = util_mod
    sys.modules["homeassistant.util.dt"] = dt_mod

    cam_mod = types.ModuleType("homeassistant.components.camera")
    class _Feat:
        STREAM = 2
    cam_mod.CameraEntityFeature = _Feat
    cam_mod._calls = []
    class _FakeStream:
        def __init__(self, eid):
            self.eid = eid
            self.providers = []
            self.started = False
        def add_provider(self, kind, timeout=30):
            self.providers.append((kind, timeout))
        async def start(self):
            self.started = True
            cam_mod._calls.append(("start", self.eid, self.providers))
    class _FakeCam:
        def __init__(self, eid):
            self.eid = eid
            self.supported_features = 2
        async def async_create_stream(self):
            return _FakeStream(self.eid)
    cam_mod.get_camera_from_entity_id = lambda hass, eid: _FakeCam(eid)
    class _Img:
        content_type = "image/jpeg"
        content = b"\xff\xd8\xff\xe0demo"
    async def _get_image(hass, eid):
        return _Img()
    cam_mod.async_get_image = _get_image
    comp = types.ModuleType("homeassistant.components")
    comp.camera = cam_mod
    sys.modules["homeassistant.components"] = comp
    sys.modules["homeassistant.components.camera"] = cam_mod


def _load(name: str, filename: str):
    pkg_name = "hc_alert_pairing_test_pkg"
    if pkg_name not in sys.modules:
        pkg = types.ModuleType(pkg_name)
        pkg.__path__ = [str(ROOT)]
        sys.modules[pkg_name] = pkg
    full = f"{pkg_name}.{filename[:-3]}"
    if full in sys.modules:
        return sys.modules[full]
    spec = importlib.util.spec_from_file_location(full, ROOT / filename)
    mod = importlib.util.module_from_spec(spec)
    assert spec and spec.loader
    sys.modules[full] = mod
    spec.loader.exec_module(mod)
    return mod


_install_ha_stubs()
alert_calls = _load("house_control_alert_calls_test", "alert_calls.py")
device_pairing = _load("house_control_device_pairing_test", "device_pairing.py")


class _FakeBus:
    def __init__(self):
        self.events = []
    def async_fire(self, event_type, data):
        self.events.append((event_type, data))


class _FakeStateObj:
    def __init__(self, state, name="Leak Sensor"):
        self.state = state
        self.name = name


class _FakeStates:
    def __init__(self, mapping=None):
        self._m = mapping or {}
    def get(self, eid):
        return self._m.get(eid)


class _FakeServices:
    def __init__(self):
        self.calls = []
    async def async_call(self, domain, service, data, blocking=False):
        self.calls.append((domain, service, data))


class _FakeTok:
    def __init__(self, tid, client_name):
        self.id = tid
        self.client_name = client_name


class _FakeUser:
    def __init__(self, uid, active=True):
        self.id = uid
        self.is_active = active
        self.refresh_tokens = {}


class _FakeAuth:
    def __init__(self):
        self.users = {"u1": _FakeUser("u1")}
        self.tokens = {}
        self.removed = []
    async def async_get_user(self, uid):
        return self.users.get(uid)
    async def async_create_refresh_token(self, user, client_name, client_icon, token_type, access_token_expiration):
        tid = f"rt_{len(self.tokens) + 1}"
        tok = _FakeTok(tid, client_name)
        self.tokens[tid] = tok
        user.refresh_tokens[tid] = tok
        return tok
    def async_create_access_token(self, tok):
        return f"llat_{tok.id}"
    def async_get_refresh_token(self, tid):
        return self.tokens.get(tid)
    def async_remove_refresh_token(self, tok):
        self.removed.append(tok.id)
        self.tokens.pop(tok.id, None)


class _FakeConfig:
    location_name = "Oakridge House"


class _FakeHass:
    def __init__(self, states=None):
        self.bus = _FakeBus()
        self.states = _FakeStates(states)
        self.services = _FakeServices()
        self.auth = _FakeAuth()
        self.config = _FakeConfig()
        self._tasks = []
    def async_create_task(self, coro):
        t = asyncio.create_task(coro)
        self._tasks.append(t)
        return t


class _FakeStateStore:
    def __init__(self):
        self.data = {
            "paired_devices": {
                "p1": {"device_id": "p1", "name": "Alex Phone", "push_endpoint": "https://ntfy.example/a", "push_secret": "s" * 24},
                "p2": {"device_id": "p2", "name": "Sam Phone", "push_endpoint": "https://ntfy.example/b", "push_secret": "t" * 24},
            },
            "paired_devices_pending": {},
            "revoked_device_ids": [],
            "alert_diagnostics": {"trace_latency": True, "recent_traces": []},
        }


class AlertCallsAndPairingTests(unittest.IsolatedAsyncioTestCase):
    async def test_hls_prewarm_and_non_blocking_snapshot(self):
        cam = sys.modules["homeassistant.components.camera"]
        cam._calls.clear()
        hass = _FakeHass({"binary_sensor.laundry_leak": _FakeStateObj("on", "Laundry Leak")})
        store = _FakeStateStore()
        pushes = []
        async def _push(dev, env):
            pushes.append((dev["device_id"], env))
            return True
        mgr = alert_calls.AlertCallManager(hass, store, lambda k: None, lambda: asyncio.sleep(0), push_sender=_push)
        call = await mgr.async_start_call(
            preset="water_leak",
            camera_entity="camera.front_door",
            active_entity_ids=["binary_sensor.laundry_leak"],
            timeout_sec=0,
        )
        await asyncio.gather(*hass._tasks)
        self.assertIsNotNone(call)
        self.assertEqual(call["active_entities"][0]["entity_id"], "binary_sensor.laundry_leak")
        self.assertEqual(len(pushes), 2)
        self.assertTrue(any(c[0] == "start" and c[1] == "camera.front_door" for c in cam._calls))
        img = mgr.get_image(call["call_id"])
        self.assertIsNotNone(img)
        self.assertEqual(img[0], "image/jpeg")

    async def test_atomic_first_answer_and_remote_cancel_plus_latency_trace(self):
        hass = _FakeHass()
        store = _FakeStateStore()
        pushes = []
        async def _push(dev, env):
            pushes.append((dev["device_id"], env))
            return True
        mgr = alert_calls.AlertCallManager(hass, store, lambda k: None, lambda: asyncio.sleep(0), push_sender=_push)
        call = await mgr.async_start_call(preset="doorbell", camera_entity="", timeout_sec=0, triggered_at_ms=10_000)
        cid = call["call_id"]
        pushes.clear()
        r1 = await mgr.async_answer(cid, "p1", "Alex")
        r2 = await mgr.async_answer(cid, "p2", "Sam")
        self.assertEqual(r1["answered_by_name"], "Alex")
        self.assertEqual(r2["answered_by_name"], "Alex")
        self.assertTrue(any(did == "p2" and env["type"] == "alert_cancelled" and env["answered_by_name"] == "Alex" for did, env in pushes))
        summary = mgr.record_latency_report(
            cid,
            "p1",
            {
                "marks": {"received": 100, "notified": 140, "screen": 340, "loaded": 420},
                "sync": {"sent": 50, "received": 70, "server_time": 10_200},
                "device": {"full_screen_intent": True, "standby_bucket": "active"},
            },
        )
        self.assertIsNotNone(summary)
        self.assertEqual(summary["sync_error_ms"], 10)
        self.assertEqual(summary["phone_ms"], 40)
        self.assertEqual(summary["load_ms"], 80)

    async def test_single_screen_broadcast_and_blocked_action_domain(self):
        hass = _FakeHass()
        store = _FakeStateStore()
        mgr = alert_calls.AlertCallManager(hass, store, lambda k: None, lambda: asyncio.sleep(0))
        call = await mgr.async_start_call(
            preset="water_leak",
            timeout_sec=0,
            actions=[
                {"id": "bad", "label": "Shell", "kind": "perform", "domain": "shell_command", "service": "run"},
                {"id": "shut", "label": "Shut Valve", "kind": "perform", "domain": "switch", "service": "turn_off", "entity_id": "switch.water_valve"},
            ],
        )
        self.assertEqual([a["id"] for a in call["actions"]], ["shut"])
        cid = call["call_id"]
        await mgr.async_run_action(cid, "p1", "shut", "u1", True)
        self.assertEqual(hass.services.calls, [("switch", "turn_off", {"entity_id": "switch.water_valve"})])
        await mgr.async_answer(cid, "p1", "Alex")
        after_p1_leave = await mgr.async_hangup(cid, "p1")
        self.assertEqual(after_p1_leave["state"], "answered")  # broadcast stays open for p2
        after_p2 = await mgr.async_decline(cid, "p2", "Sam")
        self.assertEqual(after_p2["state"], "ended")

    async def test_qr_pairing_exchange_rate_limit_orphan_sweep_and_revoke(self):
        hass = _FakeHass()
        store = _FakeStateStore()
        saved = 0
        async def _save():
            nonlocal saved
            saved += 1
        pm = device_pairing.DevicePairingManager(hass, store, _save, lambda k: None)
        created = pm.create_code("u1", "https://ha.example.com", now_ms=1_000)
        self.assertIn("housecontrol://pair?url=", created["deep_link"])
        status, payload = await pm.async_exchange(created["code"], "Pixel 9", remote_ip="1.2.3.4", now_ms=2_000)
        self.assertEqual(status, "ok")
        self.assertTrue(payload["access_token"].startswith("llat_"))
        # Single-use replay rejected
        status2, _ = await pm.async_exchange(created["code"], "Pixel 9", remote_ip="1.2.3.4", now_ms=2_500)
        self.assertEqual(status2, "invalid")
        # Orphan token swept after 10 min
        removed = await pm.async_sweep_orphan_tokens(now_ms=700_000)
        self.assertEqual(removed, 1)
        self.assertIn(payload["refresh_token_id"], hass.auth.removed)
        # Register + revoke deletes refresh token
        c2 = pm.create_code("u1", "http://192.168.1.10:8123", now_ms=800_000)
        _, p2 = await pm.async_exchange(c2["code"], "Tablet", remote_ip="1.2.3.4", now_ms=801_000)
        await pm.async_register_device(device_id="tab1", refresh_token_id=p2["refresh_token_id"], name="Wall Tablet", platform="android", user_id="u1", now_ms=802_000)
        self.assertTrue(await pm.async_revoke_device("tab1"))
        self.assertIn(p2["refresh_token_id"], hass.auth.removed)
        self.assertIn("tab1", store.data["revoked_device_ids"])
        # Push safety check
        self.assertTrue(alert_calls.is_safe_push_endpoint("https://ntfy.sh/topic"))
        self.assertTrue(alert_calls.is_safe_push_endpoint("http://192.168.1.50/topic"))
        self.assertFalse(alert_calls.is_safe_push_endpoint("http://100.64.0.1/topic"))
        self.assertFalse(alert_calls.is_safe_push_endpoint("http://user:pass@192.168.1.50/topic"))
        # Rate limit trips after 10 attempts from same IP
        for _ in range(10):
            await pm.async_exchange("badcode", "X", remote_ip="9.9.9.9", now_ms=900_000)
        rl_status, _ = await pm.async_exchange("badcode", "X", remote_ip="9.9.9.9", now_ms=900_100)
        self.assertEqual(rl_status, "rate_limited")


if __name__ == "__main__":
    unittest.main()
