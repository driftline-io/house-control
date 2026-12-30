"""Regression tests for Wave 0 (v0.28.3): SEC-1, SEC-2, SEC-4, and CTO-2."""

from __future__ import annotations

import asyncio
import base64
from datetime import timedelta
import importlib.util
import json
from pathlib import Path
import sys
import types
import unittest

ROOT = Path(__file__).resolve().parents[2]
HC_DIR = ROOT / "home-assistant" / "custom_components" / "house_control"
sys.path.insert(0, str(ROOT / "tools"))

from _ha_stubs import install_ha_stubs  # noqa: E402


def _load_pkg():
    pkg_name = "hc_w0_v0283_pkg"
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

    with install_ha_stubs():
        return (
            load("push_security"),
            load("state_tx"),
            load("rbac"),
            load("store"),
            load("ledger"),
            load("magic_pass"),
            load("alert_calls"),
            load("device_pairing"),
            load("websocket_api"),
        )


def _install_aiohttp_stub() -> None:
    if "aiohttp" in sys.modules:
        return
    aio = types.ModuleType("aiohttp")
    web = types.ModuleType("aiohttp.web")

    class _Cookie:
        def __init__(self, value: str, **attrs):
            self.value = value
            self.attrs = attrs

    class _Response:
        def __init__(self, *, text="", body=b"", content_type="text/plain", status=200, headers=None):
            self.text = text
            self.body = body
            self.content_type = content_type
            self.status = status
            self.headers = dict(headers or {})
            self.cookies: dict[str, _Cookie] = {}

        def set_cookie(self, name: str, value: str, **attrs):
            self.cookies[name] = _Cookie(value, **attrs)

        def del_cookie(self, name: str, **_attrs):
            self.cookies.pop(name, None)

    class _HTTPSeeOther(_Response):
        def __init__(self, location: str, *, headers=None):
            h = dict(headers or {})
            h["Location"] = location
            super().__init__(status=303, headers=h)

    def _json_response(payload, *, status=200, headers=None):
        return _Response(text=json.dumps(payload), content_type="application/json", status=status, headers=headers)

    web.Response = _Response
    web.HTTPSeeOther = _HTTPSeeOther
    web.json_response = _json_response
    aio.web = web
    sys.modules["aiohttp"] = aio
    sys.modules["aiohttp.web"] = web


_install_aiohttp_stub()
push_sec, state_tx, rbac_mod, store_mod, ledger_mod, mp_mod, alert_mod, pair_mod, ws_mod = _load_pkg()


def _install_registry_stubs() -> None:
    er_mod = types.ModuleType("homeassistant.helpers.entity_registry")
    dr_mod = types.ModuleType("homeassistant.helpers.device_registry")
    helpers_mod = sys.modules.setdefault("homeassistant.helpers", types.ModuleType("homeassistant.helpers"))

    class _Entry:
        def __init__(self, area_id):
            self.area_id = area_id
            self.device_id = None

    class _EntReg:
        def async_get(self, eid):
            for area in ("garage", "living", "master"):
                if area in str(eid):
                    return _Entry(area)
            return None

    class _DevReg:
        def async_get(self, _did):
            return None

    er_mod.async_get = lambda _hass: _EntReg()
    dr_mod.async_get = lambda _hass: _DevReg()
    helpers_mod.entity_registry = er_mod
    helpers_mod.device_registry = dr_mod
    sys.modules["homeassistant.helpers.entity_registry"] = er_mod
    sys.modules["homeassistant.helpers.device_registry"] = dr_mod


_install_registry_stubs()


class _FakeUser:
    def __init__(self, uid: str, name: str, is_admin: bool):
        self.id = uid
        self.name = name
        self.is_admin = is_admin
        self.is_active = True
        self.refresh_tokens = {}


class _FakeConn:
    def __init__(self, user: _FakeUser, refresh_token_id: str | None = None):
        self.user = user
        self.refresh_token_id = refresh_token_id
        self.results: list[tuple[int, dict]] = []
        self.errors: list[tuple[int, str, str]] = []

    def send_result(self, msg_id: int, payload: dict) -> None:
        self.results.append((msg_id, payload))

    def send_error(self, msg_id: int, code: str, message: str) -> None:
        self.errors.append((msg_id, code, message))


class _FakeTok:
    def __init__(self, tid: str, client_name: str):
        self.id = tid
        self.client_name = client_name


class _FakeAuth:
    def __init__(self):
        self.users: dict[str, _FakeUser] = {
            "u_admin": _FakeUser("u_admin", "Admin", True),
            "u_guest": _FakeUser("u_guest", "Guest", False),
            "u_child": _FakeUser("u_child", "Kid", False),
        }
        self.tokens: dict[str, _FakeTok] = {}
        self.removed: list[str] = []
        self.last_expiration: timedelta | None = None

    async def async_get_user(self, uid: str):
        return self.users.get(uid)

    async def async_create_refresh_token(self, user, client_name, client_icon, token_type, access_token_expiration):
        self.last_expiration = access_token_expiration
        tid = f"rt_{len(self.tokens) + len(self.removed) + 1}"
        tok = _FakeTok(tid, client_name)
        self.tokens[tid] = tok
        user.refresh_tokens[tid] = tok
        return tok

    def async_create_access_token(self, tok):
        return f"tok_{tok.id}"

    def async_get_refresh_token(self, tid: str):
        return self.tokens.get(tid)

    def async_remove_refresh_token(self, tok):
        self.removed.append(tok.id)
        self.tokens.pop(tok.id, None)


class _FakeRequest:
    def __init__(
        self,
        hass,
        *,
        user=None,
        headers=None,
        cookies=None,
        body: bytes = b"",
        remote: str = "192.168.1.50",
        secure: bool = True,
    ):
        self.app = {"hass": hass}
        self._user = user
        self.headers = headers or {}
        self.cookies = cookies or {}
        self._body = body
        self.remote = remote
        self.secure = secure

    def get(self, key, default=None):
        if key == "hass_user":
            return self._user
        return default

    async def read(self) -> bytes:
        return self._body


class _FakeState:
    def __init__(self, entity_id: str, state: str, attrs: dict | None = None):
        self.entity_id = entity_id
        self.state = state
        self.attributes = attrs or {}


class Wave0V0283SecurityAndTxTests(unittest.IsolatedAsyncioTestCase):
    def _make_env(self, states=None):
        st = store_mod.HouseControlState({})
        lock = asyncio.Lock()
        saved_count = 0

        async def _save():
            nonlocal saved_count
            saved_count += 1

        st_map = {s.entity_id: s for s in (states or [])}
        service_calls: list[tuple[str, str, dict]] = []

        async def _call_svc(domain, service, data, blocking=False):
            service_calls.append((domain, service, data))

        hass = types.SimpleNamespace(
            data={},
            auth=_FakeAuth(),
            config=types.SimpleNamespace(location_name="Oakridge"),
            bus=types.SimpleNamespace(async_fire=lambda *_a, **_kw: None),
            states=types.SimpleNamespace(get=lambda eid: st_map.get(eid), async_all=lambda: list(st_map.values())),
            services=types.SimpleNamespace(async_call=_call_svc),
        )
        led = ledger_mod.EventLedger(":memory:", max_rows=200, max_age_days=7)
        pm = pair_mod.DevicePairingManager(hass, st, _save, lambda _k: None, lock=lock)
        am = alert_mod.AlertCallManager(
            hass,
            st,
            lambda _k: None,
            _save,
            ledger=led,
            is_user_allowed_fn=rbac_mod.is_user_allowed,
            resolve_area_fn=lambda _h, eid: "garage" if "garage" in eid else ("living" if "living" in eid else ("master" if "master" in eid else None)),
            lock=lock,
        )
        runtime = {
            "state": st,
            "lock": lock,
            "save": _save,
            "save_immediate": _save,
            "notify": lambda _k: None,
            "ledger": led,
            "pairing_manager": pm,
            "alert_manager": am,
            "magic_pass_sessions": mp_mod.MagicPassSessionStore(),
        }
        hass.data["house_control"] = runtime
        return hass, runtime, st, pm, am, led, service_calls

    async def test_sec1_pairing_ownership_cap_ssrf_e2e_and_90day_renewal(self):
        hass, rt, st, pm, _am, led, _calls = self._make_env()
        try:
            key_b64 = base64.b64encode(bytes(range(1, 33))).decode("ascii")
            # 90-day lifetime on code exchange
            qr = pm.create_code("u_admin", "https://ha.example.com", now_ms=10_000)
            status, payload = await pm.async_exchange(qr["code"], "Admin Phone", remote_ip="192.168.1.10", now_ms=10_100)
            self.assertEqual(status, "ok")
            self.assertEqual(hass.auth.last_expiration, timedelta(days=90))
            self.assertEqual(payload["expires_in_days"], 90)

            # Register admin device with E2E key
            pub = await pm.async_register_device(
                device_id="admin_phone",
                refresh_token_id=payload["refresh_token_id"],
                name="Admin Phone",
                platform="android",
                user_id="u_admin",
                push_endpoint="https://ntfy.example.com/topic",
                push_secret="s" * 24,
                push_e2e_key=key_b64,
                is_admin=True,
                now_ms=10_200,
            )
            self.assertTrue(pub["has_e2e_push"])
            self.assertNotIn("push_e2e_key", pub)
            self.assertNotIn("push_secret", pub)

            # Non-admin cannot overwrite admin device_id
            with self.assertRaises(PermissionError):
                await pm.async_register_device(
                    device_id="admin_phone",
                    refresh_token_id="rt_fake",
                    name="Attacker",
                    platform="android",
                    user_id="u_guest",
                    push_endpoint="https://evil.example.com/hook",
                    is_admin=False,
                )

            # SSRF rules block loopback, metadata, CGNAT, localhost, IPv6 ULA on both http and https
            for bad in (
                "https://127.0.0.1/hook",
                "https://169.254.169.254/latest/meta-data",
                "https://[::1]/hook",
                "https://[fc00::1]/hook",
                "https://localhost/hook",
                "http://100.64.0.1/hook",
                "http://user:pass@192.168.1.50/hook",
                "http://8.8.8.8/hook",
            ):
                self.assertFalse(push_sec.is_safe_push_endpoint(bad), bad)
                self.assertFalse(await push_sec.async_is_safe_push_endpoint(bad), bad)
            self.assertTrue(push_sec.is_safe_push_endpoint("https://ntfy.sh/topic"))
            self.assertTrue(push_sec.is_safe_push_endpoint("http://192.168.1.50/topic"))

            with self.assertRaises(ValueError):
                await pm.async_register_device(
                    device_id="bad_push",
                    refresh_token_id=None,
                    name="Bad",
                    platform="android",
                    user_id="u_guest",
                    push_endpoint="https://169.254.169.254/meta",
                )

            # Device cap enforced at MAX_PAIRED_DEVICES (32)
            for idx in range(pair_mod.MAX_PAIRED_DEVICES - 1):
                await pm.async_register_device(
                    device_id=f"dev_{idx}",
                    refresh_token_id=None,
                    name=f"Dev {idx}",
                    platform="android",
                    user_id="u_guest",
                )
            with self.assertRaises(ValueError):
                await pm.async_register_device(
                    device_id="dev_overflow",
                    refresh_token_id=None,
                    name="Overflow",
                    platform="android",
                    user_id="u_guest",
                )

            # Silent 90-day renewal rotates token & revokes previous
            old_tid = payload["refresh_token_id"]
            renewed = await pm.async_renew_token(
                device_id="admin_phone",
                user_id="u_admin",
                current_refresh_token_id=old_tid,
                is_admin=False,
            )
            self.assertNotEqual(renewed["refresh_token_id"], old_tid)
            self.assertIn(old_tid, hass.auth.removed)

            # E2E push encryption produces valid AES-256-GCM envelope and fails closed on wrong key
            enc_str = push_sec.encrypt_unified_push_envelope({"type": "alert_call", "secret": "x" * 24}, key_b64, ref="r1")
            env_obj = json.loads(enc_str)
            self.assertEqual(env_obj["v"], 1)
            self.assertEqual(env_obj["ref"], "r1")
            from cryptography.hazmat.primitives.ciphers.aead import AESGCM
            raw = base64.b64decode(env_obj["enc"])
            dec = json.loads(AESGCM(bytes(range(1, 33))).decrypt(raw[:12], raw[12:], b"r1").decode("utf-8"))
            self.assertEqual(dec["type"], "alert_call")
            with self.assertRaises(ValueError):
                push_sec.encrypt_unified_push_envelope({"type": "alert_call"}, base64.b64encode(b"short").decode("ascii"))
        finally:
            led.close()

    async def test_sec2_rbac_alerts_snapshot_ledger_baton_and_unassigned_area(self):
        hass, rt, st, pm, am, led, _calls = self._make_env()
        try:
            st.update_shared_config({
                "user_access_policies": [
                    {
                        "userId": "u_guest",
                        "enabled": True,
                        "allowedAreaIds": ["living"],
                        "allowedSubViews": ["lights", "devices"],
                    },
                    {
                        "userId": "u_child",
                        "enabled": True,
                        "role": "child",
                        "allowedAreaIds": ["living"],
                        "allowedSubViews": ["lights", "security"],
                    },
                ]
            })
            # Fail closed on unassigned entity when allowed_areas is active
            self.assertFalse(rbac_mod.is_user_allowed(st.data, "u_guest", False, area_id=None, entity_id="lock.mystery")[0])
            # Child profile always blocked from security / cameras even if security subview present
            self.assertFalse(rbac_mod.is_user_allowed(st.data, "u_child", False, area_id="living", entity_id="camera.living_cam", sub_view="security")[0])

            # Non-admin state snapshot strips device_ids & declined_by from alert_calls
            await pm.async_register_device(device_id="admin_dev", refresh_token_id=None, name="Admin", platform="android", user_id="u_admin")
            call = await am.async_start_call(
                preset="doorbell",
                camera_entity="camera.living_cam",
                timeout_sec=0,
                actions=[
                    {"id": "blocked", "label": "REST", "kind": "perform", "domain": "rest_command", "service": "ping"},
                    {"id": "noent", "label": "All Off", "kind": "perform", "domain": "light", "service": "turn_off"},
                ],
            )
            self.assertEqual([a["id"] for a in call["actions"]], ["noent"])
            non_admin_snap = rbac_mod.sanitize_state_for_user(st.data, False)
            self.assertNotIn("device_ids", non_admin_snap["alert_calls"]["active"][0])
            self.assertNotIn("declined_by", non_admin_snap["alert_calls"]["active"][0])

            # Non-admin cannot spoof admin device_id on ws_alert_answer / hangup / report_timing
            guest_conn = _FakeConn(hass.auth.users["u_guest"])
            await ws_mod.ws_alert_answer(hass, guest_conn, {"id": 1, "call_id": call["call_id"], "device_id": "admin_dev"})
            self.assertEqual(guest_conn.errors[-1][1], "unauthorized")
            await ws_mod.ws_alert_hangup(hass, guest_conn, {"id": 2, "call_id": call["call_id"], "device_id": "admin_dev"})
            self.assertEqual(guest_conn.errors[-1][1], "unauthorized")
            await ws_mod.ws_alert_report_timing(hass, guest_conn, {"id": 3, "call_id": call["call_id"], "device_id": "admin_dev", "report": {}})
            self.assertEqual(guest_conn.errors[-1][1], "unauthorized")

            # Non-admin alert action without entity_id is rejected
            with self.assertRaises(PermissionError):
                await am.async_run_action(call["call_id"], "u_guest", "noent", "u_guest", False)

            # AlertCallSnapshotView enforces auth + RBAC + child deny
            am._images[call["call_id"]] = ("image/jpeg", b"\xff\xd8demo")
            snap_view = ws_mod.AlertCallSnapshotView()
            self.assertEqual((await snap_view.get(_FakeRequest(hass, user=None), call["call_id"])).status, 401)
            self.assertEqual((await snap_view.get(_FakeRequest(hass, user=hass.auth.users["u_guest"]), call["call_id"])).status, 403)
            self.assertEqual((await snap_view.get(_FakeRequest(hass, user=hass.auth.users["u_child"]), call["call_id"])).status, 403)
            self.assertEqual((await snap_view.get(_FakeRequest(hass, user=hass.auth.users["u_admin"]), call["call_id"])).status, 200)

            # ws_while_you_were_out filters out internal mutations & unauthorized rooms for non-admins
            led.append("mutation", "ha_brain", "shared_config", "ok", ts_ms=5_000)
            led.append("command", "Admin", "light.master_lamp", "ok", ts_ms=6_000)
            led.append("command", "Guest", "light.living_lamp", "ok", ts_ms=7_000)
            await ws_mod.ws_while_you_were_out(hass, guest_conn, {"id": 10, "since_ms": 1_000})
            self.assertEqual([e["entity_id"] for e in guest_conn.results[-1][1]["events"]], ["light.living_lamp"])

            # ws_ack_baton & ws_claim_appliance allow non-climate user (copy-paste bug fixed!)
            await ws_mod.ws_ack_baton(hass, guest_conn, {"id": 11, "baton_id": "b1", "title": "Laundry", "done": True})
            self.assertEqual(guest_conn.results[-1][0], 11)
            await ws_mod.ws_claim_appliance(hass, guest_conn, {"id": 12, "entity_id": "switch.living_washer", "appliance_name": "Washer"})
            self.assertEqual(guest_conn.results[-1][0], 12)
        finally:
            led.close()

    async def test_sec4_magic_pass_cookie_csp_csrf_body_limit_and_cover_block(self):
        states = [
            _FakeState("light.living_a", "on", {"friendly_name": "Lamp A"}),
            _FakeState("light.living_b", "on", {"friendly_name": "Lamp B"}),
            _FakeState("cover.living_garage", "closed", {"friendly_name": "Garage", "device_class": "garage"}),
            _FakeState("cover.living_blind", "open", {"friendly_name": "Blind", "device_class": "blind"}),
        ]
        hass, rt, st, _pm, _am, led, svc_calls = self._make_env(states)
        try:
            rec, tok = st.issue_magic_pass({
                "role": "guest",
                "label": "Guest Suite",
                "area_ids": ["living"],
                "entity_ids": ["light.living_a", "cover.living_garage", "cover.living_blind"],
                "checkout_sweep": True,
            })
            # Garage/gate covers blocked even when listed on pass
            ok_g, _, _ = mp_mod.authorize_magic_pass_action(rec, "cover", "open_cover", "cover.living_garage", {}, "living", entity_device_class="garage")
            self.assertFalse(ok_g)
            ok_gate, _, _ = mp_mod.authorize_magic_pass_action(rec, "cover", "open_cover", "cover.front_gate", {}, "living")
            self.assertFalse(ok_gate)

            # Bootstrap GET redirects 303 with HttpOnly SameSite=Strict cookie & no-referrer
            portal_view = ws_mod.MagicPassPortalView()
            boot_resp = await portal_view.get(_FakeRequest(hass, secure=True), tok)
            self.assertEqual(boot_resp.status, 303)
            self.assertEqual(boot_resp.headers["Location"], "/api/house_control/pass/portal")
            self.assertEqual(boot_resp.headers["Referrer-Policy"], "no-referrer")
            sid = boot_resp.cookies[mp_mod.PASS_SESSION_COOKIE].value
            sess = rt["magic_pass_sessions"].get_session(sid)
            self.assertIsNotNone(sess)

            # Session HTML portal uses CSP nonce, zero unsafe-inline, zero onclick=, zero bearer token, hides garage cover
            sess_view = ws_mod.MagicPassPortalSessionView()
            html_resp = await sess_view.get(_FakeRequest(hass, cookies={mp_mod.PASS_SESSION_COOKIE: sid}))
            self.assertEqual(html_resp.status, 200)
            csp = html_resp.headers["Content-Security-Policy"]
            self.assertNotIn("unsafe-inline", csp)
            self.assertIn("nonce-", csp)
            self.assertNotIn("onclick=", html_resp.text)
            self.assertNotIn(tok, html_resp.text)
            self.assertNotIn("cover.living_garage", html_resp.text)

            # Action endpoint rejects bad Origin, missing CSRF, oversized body (>64KB), and allows valid cookie+CSRF
            act_view = ws_mod.MagicPassCookieActionView()
            bad_origin = await act_view.post(_FakeRequest(
                hass,
                headers={"Host": "ha.local", "Origin": "https://evil.example", "X-HC-CSRF": sess["csrf_token"]},
                cookies={mp_mod.PASS_SESSION_COOKIE: sid},
                body=b"{}",
            ))
            self.assertEqual(bad_origin.status, 403)
            bad_csrf = await act_view.post(_FakeRequest(
                hass,
                headers={"Host": "ha.local", "Origin": "https://ha.local", "X-HC-CSRF": "wrong"},
                cookies={mp_mod.PASS_SESSION_COOKIE: sid},
                body=b"{}",
            ))
            self.assertEqual(bad_csrf.status, 403)
            too_big = await act_view.post(_FakeRequest(
                hass,
                headers={"Host": "ha.local", "Origin": "https://ha.local", "X-HC-CSRF": sess["csrf_token"]},
                cookies={mp_mod.PASS_SESSION_COOKIE: sid},
                body=b"x" * (mp_mod.MAX_PASS_ACTION_BODY_BYTES + 10),
            ))
            self.assertEqual(too_big.status, 413)

            # Checkout sweep honors entity_ids allowlist (turns off light.living_a, NOT light.living_b!)
            ok_chk = await act_view.post(_FakeRequest(
                hass,
                headers={"Host": "ha.local", "Origin": "https://ha.local", "X-HC-CSRF": sess["csrf_token"]},
                cookies={mp_mod.PASS_SESSION_COOKIE: sid},
                body=b'{"action":"checkout"}',
            ))
            self.assertEqual(ok_chk.status, 200)
            self.assertEqual([c[2]["entity_id"] for c in svc_calls], ["light.living_a"])
        finally:
            led.close()

    async def test_cto2_coalesced_store_saver_batches_writes(self):
        saves = 0

        class _FakeStore:
            def __init__(self):
                self.cb = None
                self.delay = 0.0

            def async_delay_save(self, cb, delay):
                self.cb = cb
                self.delay = delay

            async def async_save(self, _data):
                nonlocal saves
                saves += 1

        fake_store = _FakeStore()
        st = store_mod.HouseControlState({})
        saver = state_tx.CoalescedStoreSaver(fake_store, st, delay_sec=1.5)
        for _ in range(5):
            await saver.async_save()
        self.assertEqual(saves, 0)
        self.assertIsNotNone(fake_store.cb)
        await saver.async_flush()
        self.assertEqual(saves, 1)
        await saver.async_flush()
        self.assertEqual(saves, 1)  # not dirty anymore


if __name__ == "__main__":
    unittest.main()
