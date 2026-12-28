"""Unit tests for the House Control HA custom integration brain & store."""

import importlib.util
import json
import pathlib
import subprocess
import sys
import tempfile
import types
import unittest

COMP_DIR = (
    pathlib.Path(__file__).resolve().parent.parent
    / "custom_components"
    / "house_control"
)


def _load_pkg_module(name: str):
    pkg_name = "house_control_test_pkg"
    if pkg_name not in sys.modules:
        pkg = types.ModuleType(pkg_name)
        pkg.__path__ = [str(COMP_DIR)]
        sys.modules[pkg_name] = pkg
    spec = importlib.util.spec_from_file_location(f"{pkg_name}.{name}", COMP_DIR / f"{name}.py")
    mod = importlib.util.module_from_spec(spec)
    sys.modules[f"{pkg_name}.{name}"] = mod
    spec.loader.exec_module(mod)
    return mod


const = _load_pkg_module("const")
store_mod = _load_pkg_module("store")
brain_mod = _load_pkg_module("brain")
push_hub_mod = _load_pkg_module("push_hub")


def _load_ws_module():
    if "house_control_test_pkg.websocket_api" in sys.modules:
        return sys.modules["house_control_test_pkg.websocket_api"]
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
    keys = ("homeassistant", "homeassistant.components", "homeassistant.components.websocket_api", "homeassistant.core", "voluptuous")
    saved = {k: sys.modules.get(k) for k in keys}
    try:
        sys.modules["homeassistant"] = ha_mod
        sys.modules["homeassistant.components"] = ha_comp
        sys.modules["homeassistant.components.websocket_api"] = ha_ws
        sys.modules["homeassistant.core"] = ha_core
        sys.modules["voluptuous"] = vol_mod
        return _load_pkg_module("websocket_api")
    finally:
        for k, old in saved.items():
            if old is None:
                sys.modules.pop(k, None)
            else:
                sys.modules[k] = old


class HouseControlBrainTests(unittest.TestCase):
    def test_store_atomic_baton_claim_and_promise(self):
        st = store_mod.HouseControlState()
        baton = st.ack_baton("meds", "Daily Meds", True, "Sam", now_ms=10_000)
        self.assertEqual(baton["done_by"], "Sam")
        self.assertEqual(st.data["version"], 1)

        claim = st.claim_appliance("sensor.washer_power", "Washer", "Alex", now_ms=20_000)
        self.assertEqual(claim["claimed_by"], "Alex")
        self.assertFalse(st.prune_expired_claims(now_ms=20_000 + 60_000))
        self.assertTrue(st.prune_expired_claims(now_ms=20_000 + 5 * 3600 * 1000))
        self.assertEqual(st.data["appliance_claims"], {})

        st.add_promise({"id": "p1", "trigger_kind": "at_time", "trigger_at_ms": 50_000}, now_ms=30_000)
        self.assertEqual(len(st.data["promises"]), 1)
        self.assertTrue(st.remove_promise("p1", now_ms=60_000))
        self.assertEqual(st.data["promises"], [])

    def test_thermostat_turns_off_on_missing_sensor_or_max_run(self):
        cfg = {"enabled": True, "target_temp_c": 21.0, "hysteresis_c": 0.5, "mode": "heat"}
        self.assertEqual(brain_mod.evaluate_thermostat(cfg, "on", 1000.0, None, now_sec=1100.0), "turn_off")
        self.assertEqual(
            brain_mod.evaluate_thermostat(cfg, "on", 1000.0, 18.0, now_sec=1000.0 + 4 * 3600),
            "turn_off",
        )
        self.assertEqual(brain_mod.evaluate_thermostat(cfg, "off", 1000.0, 19.5, now_sec=1100.0), "turn_on")
        # Also supports Android camelCase schema
        camel = {"enabled": True, "switchEntityId": "switch.heater", "targetTempC": 21.0, "hysteresisC": 0.5, "mode": "cool"}
        norm = brain_mod.normalize_thermostat(camel)
        self.assertEqual(norm["switch_entity_id"], "switch.heater")
        self.assertEqual(brain_mod.evaluate_thermostat(camel, "off", 1000.0, 22.0, now_sec=1100.0), "turn_on")

    def test_security_allowlists_and_sync_mutators(self):
        # Promise validation rejects dangerous HA domains & accepts Android HousePromise camelCase format
        with self.assertRaises(ValueError):
            brain_mod.validate_promise({"domain": "homeassistant", "service": "restart"})
        with self.assertRaises(ValueError):
            brain_mod.validate_promise({"domain": "shell_command", "service": "run_it"})
        valid = brain_mod.validate_promise({
            "id": "",
            "domain": "light",
            "service": "turn_off",
            "entityId": "light.porch",
            "triggerKind": "at_time",
            "triggerAtMs": 500,
        })
        self.assertEqual(valid["calls"][0]["entity_id"], "light.porch")

        # Thermostat validation rejects non-switch domains like lock.*
        with self.assertRaises(ValueError):
            brain_mod.normalize_thermostat({"switchEntityId": "lock.front_door"})

        # sync_promises assigns missing IDs & sync_thermostats updates list atomically
        st = store_mod.HouseControlState()
        synced_p = st.sync_promises([{"triggerKind": "sunset", "notifyOnly": True}], now_ms=100)
        self.assertEqual(len(synced_p), 1)
        self.assertTrue(bool(synced_p[0]["id"]))
        synced_t = st.sync_thermostats([{"switch_entity_id": "switch.heater", "target_temp_c": 20.5}], now_ms=200)
        self.assertEqual(len(synced_t), 1)

    def test_section_timestamps_isolate_batons_and_claims_from_unrelated_writes_and_cap_batons(self):
        st = store_mod.HouseControlState()
        st.ack_baton("meds", "Daily Meds", False, "", now_ms=1_000)
        st.claim_appliance("sensor.washer", "Washer", "Sam", now_ms=1_000)
        st.prune_expired_claims(now_ms=20_000_000)
        self.assertEqual(st.data["batons_updated_at_ms"], 1_000)
        self.assertEqual(st.data["claims_updated_at_ms"], 20_000_000)

        # Unrelated promise / shared config writes bump updated_at_ms but NOT batons/claims section timestamps
        st.sync_promises([{"id": "p1", "triggerKind": "sunset", "notifyOnly": True}], now_ms=25_000_000)
        self.assertEqual(st.data["updated_at_ms"], 25_000_000)
        self.assertEqual(st.data["batons_updated_at_ms"], 1_000)
        self.assertEqual(st.data["claims_updated_at_ms"], 20_000_000)

        # Baton store stays capped at MAX_BATONS_COUNT
        for i in range(store_mod.MAX_BATONS_COUNT + 15):
            st.ack_baton(f"baton_{i}", f"Baton {i}", True, "Sam", now_ms=1_000 + i)
        self.assertLessEqual(len(st.data["batons"]), store_mod.MAX_BATONS_COUNT)

    def test_promise_due_modes(self):
        states = {
            "sun.sun": {"state": "below_horizon"},
            "person.alex": {"state": "not_home"},
            "lock.front_door": {"state": "unlocked"},
        }
        self.assertTrue(brain_mod.is_promise_due({"trigger_kind": "sunset"}, states, now_ms=1000))
        self.assertTrue(brain_mod.is_promise_due({"trigger_kind": "everyone_away"}, states, now_ms=1000))
        self.assertTrue(
            brain_mod.is_promise_due(
                {"trigger_kind": "entity_state", "condition_entity": "lock.front_door", "condition_state": "unlocked"},
                states,
                now_ms=1000,
            )
        )
        self.assertTrue(brain_mod.is_promise_due({"trigger_kind": "at_time", "trigger_at_ms": 500}, states, now_ms=1000))
        self.assertTrue(
            brain_mod.is_promise_due(
                {"triggerKind": "entity_state", "triggerConditionEntity": "lock.front_door", "triggerConditionState": "UNLOCKED"},
                states,
                now_ms=1000,
            )
        )

    def test_installer_local_config_idempotent(self):
        installer = pathlib.Path(__file__).resolve().parent.parent / "install-ha.sh"
        with tempfile.TemporaryDirectory() as tmp:
            cfg_dir = pathlib.Path(tmp)
            cfg_yaml = cfg_dir / "configuration.yaml"
            cfg_yaml.write_text("homeassistant:\n  name: Test\n", encoding="utf-8")
            subprocess.run([str(installer), "--target", str(cfg_dir)], check=True)
            self.assertTrue((cfg_dir / "custom_components" / "house_control" / "manifest.json").is_file())
            self.assertIn("packages: !include_dir_named packages", cfg_yaml.read_text(encoding="utf-8"))
            # Re-run to verify idempotency
            subprocess.run([str(installer), "--target", str(cfg_dir)], check=True)
            self.assertEqual(cfg_yaml.read_text(encoding="utf-8").count("packages: !include_dir_named packages"), 1)

    def test_shared_core_contracts_fixture_parity(self):
        fixture_path = pathlib.Path(__file__).resolve().parent.parent.parent / "shared-contracts" / "fixtures" / "core_contracts.json"
        data = json.loads(fixture_path.read_text(encoding="utf-8"))
        brain_c = data["haBrainContract"]
        for d in brain_c["allowedPromiseDomains"]:
            validated = brain_mod.validate_promise({"domain": d, "service": "turn_on", "entityId": f"{d}.test"})
            self.assertEqual(validated["calls"][0]["domain"], d)
        for d in brain_c["blockedPromiseDomains"]:
            with self.assertRaises(ValueError):
                brain_mod.validate_promise({"domain": d, "service": "turn_on", "entityId": f"{d}.test"})
        for case in brain_c["thermostatCases"]:
            cfg = {"enabled": True, "target_temp_c": case["targetC"], "hysteresis_c": case["hysteresisC"], "mode": case["mode"]}
            res = brain_mod.evaluate_thermostat(
                cfg,
                case["switchState"],
                10_000.0 - case["onDurationSec"],
                case["tempC"],
                now_sec=10_000.0,
            )
            self.assertEqual(res, case["expected"])
        self.assertEqual(tuple(brain_c["trackedSections"]), push_hub_mod.TRACKED_SECTIONS)
        mig_cases = data.get("spaceMigration", {}).get("cases", [])
        self.assertTrue(len(mig_cases) >= 10)
        self.assertTrue(any(c["input"] == "UnknownLegacyTab" and c["expectedSubViews"] == [] for c in mig_cases))

    def test_push_hub_delta_subscription_and_auto_prune(self):
        st = store_mod.HouseControlState()
        hub = push_hub_mod.HouseControlPushHub()
        received = []
        failing_called = []

        unsub_ok = hub.subscribe(1, received.append)
        hub.subscribe(2, lambda _ev: (_ for _ in ()).throw(RuntimeError("socket closed")) if not failing_called else None)
        self.assertEqual(hub.subscriber_count(), 2)

        st.ack_baton("meds", "Daily Meds", True, "Alex", now_ms=1_000)
        delta = hub.publish(st.data, ["batons", "batons", "unknown_field"])
        self.assertEqual(delta["version"], 1)
        self.assertEqual(delta["updated_at_ms"], 1_000)
        self.assertEqual(delta["changed"], ["batons"])
        self.assertIn("batons", delta)
        self.assertNotIn("promises", delta)
        self.assertEqual(len(received), 1)
        self.assertEqual(received[0]["batons"]["meds"]["done_by"], "Alex")
        # Dead subscriber #2 was pruned automatically
        self.assertEqual(hub.subscriber_count(), 1)

        st.add_promise({"id": "p_push", "trigger_kind": "sunset"}, now_ms=2_000)
        hub.publish(st.data, ["promises"])
        self.assertEqual(len(received), 2)
        self.assertEqual(received[1]["changed"], ["promises"])
        self.assertEqual(received[1]["promises"][0]["id"], "p_push")

        unsub_ok()
        self.assertEqual(hub.subscriber_count(), 0)
        st.claim_appliance("sensor.dryer", "Dryer", "Sam", now_ms=3_000)
        hub.publish(st.data, ["appliance_claims"])
        self.assertEqual(len(received), 2)


    def test_installer_skips_colliding_helpers_and_parses_cleanly(self):
        installer = pathlib.Path(__file__).resolve().parent.parent / "install-ha.sh"
        with tempfile.TemporaryDirectory() as tmp:
            t = pathlib.Path(tmp)
            (t / "configuration.yaml").write_text(
                "homeassistant:\n  packages: !include_dir_named packages\ninput_boolean:\n  clothes_dryer_running:\n    name: Existing\n",
                encoding="utf-8",
            )
            (t / "scripts.yaml").write_text("broadcast_message:\n  alias: Existing\n", encoding="utf-8")
            (t / "automations.yaml").write_text("- id: clothes_dryer_running_state\n  alias: Existing\n", encoding="utf-8")
            (t / "packages").mkdir()
            (t / "packages" / "house_console_helpers.yaml").write_text("stale: true\n", encoding="utf-8")
            res = subprocess.run(["bash", str(installer), "--target", tmp, "--skip-restart"], capture_output=True, text=True)
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertFalse((t / "packages" / "house_console_helpers.yaml").exists())
            cfg_txt = (t / "configuration.yaml").read_text(encoding="utf-8")
            self.assertEqual(cfg_txt.count("packages:"), 1)

    def test_non_admin_redaction_and_shared_config_allowlist(self):
        st = store_mod.HouseControlState()
        patch = store_mod.validate_shared_config_patch({"homeName": "Oakridge", "haBrainMode": True})
        st.update_shared_config(patch)
        st.ack_baton("meds", "Evening Meds", True, "Sam")
        st.claim_appliance("binary_sensor.washer", "Washer", "Jordan")
        st.sync_promises([{"id": "p1", "label": "Lock up", "domain": "lock", "service": "lock", "entityId": "lock.front"}])
        st.sync_thermostats([{"id": "t1", "switchEntityId": "switch.heater", "tempSensorEntityId": "sensor.temp"}])
        with self.assertRaises(ValueError):
            store_mod.validate_shared_config_patch({"wifiPassword": "secret"})
        with self.assertRaises(ValueError):
            store_mod.validate_shared_config_patch({"homeName": {"nested_api_token": "abc"}})
        non_admin = store_mod.sanitize_state_for_user(st.data, is_admin=False)
        self.assertEqual(non_admin["promises"], [])
        self.assertEqual(non_admin["thermostats"], [])
        self.assertIn("meds", non_admin["batons"])
        self.assertIn("binary_sensor.washer", non_admin["appliance_claims"])
        self.assertEqual(non_admin["shared_config"].get("homeName"), "Oakridge")
        admin = store_mod.sanitize_state_for_user(st.data, is_admin=True)
        self.assertEqual(len(admin["promises"]), 1)
        self.assertEqual(len(admin["thermostats"]), 1)
        admin_events, guest_events = [], []
        hub = push_hub_mod.HouseControlPushHub()
        hub.subscribe(1, admin_events.append, is_admin=True)
        hub.subscribe(2, guest_events.append, is_admin=False)
        hub.publish(st.data, ["promises", "thermostats"])
        self.assertEqual(len(admin_events), 1)
        self.assertEqual(len(guest_events), 0)
        hub.publish(st.data, ["batons"])
        self.assertEqual(len(guest_events), 1)
        self.assertIn("batons", guest_events[0])

    def test_helpers_yaml_and_partial_collision_valid_yaml(self):
        pkg_yaml = pathlib.Path(__file__).resolve().parent.parent / "packages" / "house_console_helpers.yaml"
        installer = pathlib.Path(__file__).resolve().parent.parent / "install-ha.sh"
        try:
            import yaml
        except ImportError:
            yaml = None
        if yaml is not None:
            loaded = yaml.safe_load(pkg_yaml.read_text(encoding="utf-8"))
            self.assertIsInstance(loaded, dict)
            self.assertIn("script", loaded)
            self.assertIn("input_boolean", loaded)
            self.assertIn("automation", loaded)
        with tempfile.TemporaryDirectory() as tmp:
            t = pathlib.Path(tmp)
            (t / "configuration.yaml").write_text("packages: !include_dir_named packages\n", encoding="utf-8")
            (t / "scripts.yaml").write_text("broadcast_message:\n  alias: Existing\n", encoding="utf-8")
            res = subprocess.run(["bash", str(installer), "--target", tmp, "--skip-restart"], capture_output=True, text=True)
            self.assertEqual(res.returncode, 0, res.stderr)
            out_file = t / "packages" / "house_console_helpers.yaml"
            self.assertTrue(out_file.exists())
            out_txt = out_file.read_text(encoding="utf-8")
            self.assertNotIn("broadcast_message:", out_txt)
            self.assertIn("clothes_dryer_running:", out_txt)
            if yaml is not None:
                parsed = yaml.safe_load(out_txt)
                self.assertIsInstance(parsed, dict)
                self.assertNotIn("script", parsed)
                self.assertIn("input_boolean", parsed)

    def test_store_caps_nonfinite_thermostat_and_websocket_handlers(self):
        st = store_mod.HouseControlState()
        for i in range(store_mod.MAX_APPLIANCE_CLAIMS_COUNT + 10):
            st.claim_appliance(f"switch.app_{i}", f"App {i}", "Sam", now_ms=10_000 + i)
        self.assertLessEqual(len(st.data["appliance_claims"]), store_mod.MAX_APPLIANCE_CLAIMS_COUNT)
        for i in range(store_mod.MAX_RESCUE_LAMPS_COUNT + 10):
            st.set_rescue_snapshot(f"light.l_{i}", {"captured_at_ms": 10_000 + i}, now_ms=20_000)
        self.assertLessEqual(len(st.data["rescue_lamps"]), store_mod.MAX_RESCUE_LAMPS_COUNT)
        for i in range(store_mod.MAX_AUTOMATION_RESPECT_COUNT + 10):
            st.set_automation_respect(f"r_{i}", f"Rule {i}", True, now_ms=30_000 + i)
        self.assertLessEqual(len(st.data["automation_respect"]), store_mod.MAX_AUTOMATION_RESPECT_COUNT)

        with self.assertRaises(ValueError):
            brain_mod.normalize_thermostat({"switchEntityId": "switch.heater", "targetTempC": float("nan")})
        self.assertEqual(
            brain_mod.evaluate_thermostat({"enabled": True}, "on", 1000.0, float("nan"), now_sec=1100.0),
            "turn_off",
        )
        cleaned_promise = brain_mod.validate_promise({"domain": "light", "service": "turn_on", "evil_extra": "drop_me"})
        self.assertNotIn("evil_extra", cleaned_promise)

        import asyncio
        ws_mod = _load_ws_module()

        class FakeConn:
            def __init__(self, admin: bool = True):
                self.user = types.SimpleNamespace(is_admin=admin, name="Admin")
                self.subscriptions = {}
                self.results = []
                self.errors = []
                self.events = []

            def send_result(self, mid, res):
                self.results.append((mid, res))

            def send_error(self, mid, code, msg):
                self.errors.append((mid, code, msg))

            def send_message(self, msg):
                self.events.append(msg)

        empty_hass = types.SimpleNamespace(data={})
        c_missing = FakeConn()
        ws_mod.ws_get_state(empty_hass, c_missing, {"id": 1})
        self.assertEqual(c_missing.errors[0][1], "not_loaded")

        async def _run_ws_checks():
            hub = push_hub_mod.HouseControlPushHub()
            lock = asyncio.Lock()
            saved_calls = []
            notified = []

            async def _save():
                saved_calls.append(1)

            hass = types.SimpleNamespace(
                data={
                    const.DOMAIN: {
                        "state": st,
                        "lock": lock,
                        "save": _save,
                        "notify": notified.extend,
                        "push_hub": hub,
                    }
                },
                states=types.SimpleNamespace(get=lambda _eid: None),
            )
            c1, c2 = FakeConn(), FakeConn()
            ws_mod.ws_subscribe(hass, c1, {"id": 1})
            ws_mod.ws_subscribe(hass, c2, {"id": 1})
            self.assertEqual(hub.subscriber_count(), 2)
            c1.subscriptions[1]()
            self.assertEqual(hub.subscriber_count(), 1)

            await ws_mod.ws_record_kept_quiet(hass, c1, {"id": 2, "rule_id": "r1", "rule_title": "Hall", "reason_code": "quiet"})
            await ws_mod.ws_rehearse_emergency(hass, c1, {"id": 3, "room_speaker_count": 1})
            await ws_mod.ws_set_energy_watch(hass, c1, {"id": 4, "config": {"fuse_amps": float("nan")}})
            self.assertEqual(c1.errors[-1][1], "invalid_format")
            self.assertTrue(any("kept_quiet" in res for _, res in c1.results))
            self.assertTrue(any("rehearsal" in res for _, res in c1.results))

            await ws_mod.ws_report_panel_state(hass, c1, {
                "id": 5, "slug": "Hallway Tablet", "name": "Hallway", "mode": "night", "dark": True, "lux": 2.4, "battery_pct": 88,
            })
            self.assertEqual(c1.results[-1][1]["panel"]["slug"], "hallway_tablet")
            await ws_mod.ws_set_panel_option(hass, c1, {
                "id": 6, "slug": "hallway_tablet", "option": "knock_at_night", "value": True,
            })
            self.assertTrue(c1.results[-1][1]["panel"]["knock_at_night"])
            await ws_mod.ws_set_panel_option(hass, c1, {
                "id": 7, "slug": "hallway_tablet", "option": "bad_option", "value": True,
            })
            self.assertEqual(c1.errors[-1][1], "invalid_format")
            c_non_admin = FakeConn(admin=False)
            await ws_mod.ws_report_panel_state(hass, c_non_admin, {"id": 8, "slug": "hallway"})
            self.assertEqual(c_non_admin.errors[-1][1], "unauthorized")

        asyncio.run(_run_ws_checks())

    def test_wall_panel_state_hysteresis_store_redaction_and_py_compile(self):
        from datetime import time as dtime
        import py_compile

        panel_mod = _load_pkg_module("panel_state")
        self.assertEqual(panel_mod.band_for(dtime(12, 0), dtime(7, 0), dtime(20, 0)), "day")
        self.assertEqual(panel_mod.band_for(dtime(22, 0), dtime(7, 0), dtime(20, 0)), "evening")
        self.assertTrue(panel_mod.next_dark(False, 3.0, 5.0, 10.0, None, 15.0))
        self.assertTrue(panel_mod.next_dark(True, 20.0, 5.0, 10.0, 5.0, 15.0))
        self.assertFalse(panel_mod.next_dark(True, 20.0, 5.0, 10.0, 15.0, 15.0))
        self.assertTrue(panel_mod.night_allowed(dtime(13, 0), None, None, dtime(7, 0), dtime(20, 0)))
        self.assertFalse(panel_mod.night_allowed(dtime(13, 0), dtime(20, 0), dtime(7, 0), dtime(7, 0), dtime(20, 0)))
        self.assertEqual(panel_mod.next_mode("day", True, True, False, True, 30.0, 30.0, False), "night")
        self.assertEqual(panel_mod.next_mode("day", True, True, False, False, 0.0, 30.0, True), "night")
        self.assertFalse(panel_mod.should_settle_reload(True, False, 59.0, True, 15.0, False))
        self.assertTrue(panel_mod.should_settle_reload(True, False, 60.0, True, 10.0, False))

        st = store_mod.HouseControlState()
        for i in range(store_mod.MAX_PANELS_COUNT + 5):
            st.report_panel_state({"slug": f"panel_{i}", "name": f"Panel {i}", "lux": 4.2, "dark": True}, now_ms=10_000 + i)
        self.assertLessEqual(len(st.data["wall_panels"]), store_mod.MAX_PANELS_COUNT)

        st.set_panel_option("panel_36", "photos_at_night", True, now_ms=20_000)
        self.assertTrue(st.data["wall_panels"]["panel_36"]["photos_at_night"])
        non_admin_state = store_mod.sanitize_state_for_user(st.data, is_admin=False)
        self.assertEqual(non_admin_state["wall_panels"], {})
        guest_delta = store_mod.sanitize_delta_for_user(push_hub_mod.build_delta_event(st.data, ["wall_panels"]), is_admin=False)
        self.assertIsNone(guest_delta)

        # Ensure every python file in the custom integration (including entity/sensor/binary_sensor/switch) compiles cleanly
        for py_file in sorted(COMP_DIR.glob("*.py")):
            py_compile.compile(str(py_file), doraise=True)

    def test_sentinel_webhook_redaction_scoping_and_constant_time_auth(self):
        import asyncio
        sentinel_mod = _load_pkg_module("sentinel")
        ws_mod = _load_ws_module()

        # Secret redaction on untrusted alert annotations/labels
        raw_txt = "Fail https://user:pass@host.local/hook?token=supersecret Bearer eyJaaaaaaa.bbbbbbb.ccccccc"
        red = sentinel_mod.redact_sentinel_text(raw_txt)
        self.assertNotIn("supersecret", red)
        self.assertNotIn("eyJaaaaaaa", red)
        self.assertNotIn(":pass@", red)

        # Fail closed when Sentinel secret is unset
        st = store_mod.HouseControlState()
        lock = asyncio.Lock()
        saved = []
        notified = []

        class FakeStates:
            def async_all(self):
                return [
                    types.SimpleNamespace(
                        entity_id="binary_sensor.frigate_problem",
                        state="on",
                        attributes={"friendly_name": "Frigate Problem"},
                    )
                ]

        hass = types.SimpleNamespace(
            states=FakeStates(),
            data={
                const.DOMAIN: {
                    "state": st,
                    "lock": lock,
                    "save": lambda: asyncio.sleep(0, result=saved.append(True)),
                    "notify": lambda keys: notified.extend(keys),
                }
            },
        )

        class FakeConn:
            def __init__(self, admin=True):
                self.user = types.SimpleNamespace(is_admin=admin, name="Admin" if admin else "Kid")
                self.results = []
                self.errors = []

            def send_result(self, mid, res):
                self.results.append((mid, res))

            def send_error(self, mid, code, msg):
                self.errors.append((mid, code, msg))

        async def _run_sentinel():
            # Unconfigured webhook returns 403
            c_disabled, _ = await ws_mod.process_sentinel_grafana_post(hass, "Bearer anything", b"{}")
            self.assertEqual(c_disabled, 403)

            # Configure generates a token, stores only sha256 digest (not raw token in state)
            admin_conn = FakeConn(admin=True)
            await ws_mod.ws_configure_sentinel(hass, admin_conn, {"id": 1, "action": "generate"})
            token = admin_conn.results[-1][1]["token"]
            self.assertTrue(token.startswith("hcsec_"))
            self.assertNotEqual(st.data["sentinel_secret_sha256"], token)
            self.assertNotIn("sentinel_secret_sha256", store_mod.sanitize_state_for_user(st.data, True))

            # Wrong bearer token denied 403
            c_bad, _ = await ws_mod.process_sentinel_grafana_post(hass, "Bearer wrong-token", b"{}")
            self.assertEqual(c_bad, 403)

            # Firing alert ingests cleanly with HA state correlation & non-admin isolation
            firing_body = json.dumps({
                "status": "firing",
                "alerts": [{
                    "status": "firing",
                    "fingerprint": "fp123",
                    "labels": {"alertname": "ContainerDown", "severity": "critical", "container": "frigate"},
                    "annotations": {"summary": "Bearer secret123 container stopped"},
                    "values": {"B": 1},
                }],
            }).encode("utf-8")
            c_ok, body_ok = await ws_mod.process_sentinel_grafana_post(hass, f"Bearer {token}", firing_body)
            self.assertEqual(c_ok, 200)
            self.assertEqual(body_ok["count"], 1)
            inc = st.data["sentinel_incidents"][0]
            self.assertEqual(inc["status"], "firing")
            self.assertEqual(inc["severity"], "critical")
            self.assertFalse(any("secret123" in r["value"] for r in inc["rows"]))
            self.assertTrue(any(r["label"] == "HA correlation" and "binary_sensor.frigate_problem=on" in r["value"] for r in inc["rows"]))

            # Non-admin sees no sentinel incidents and no delta leak
            kid_state = store_mod.sanitize_state_for_user(st.data, is_admin=False)
            self.assertEqual(kid_state["sentinel_incidents"], [])
            self.assertFalse(kid_state["sentinel_configured"])
            self.assertIsNone(store_mod.sanitize_delta_for_user(push_hub_mod.build_delta_event(st.data, ["sentinel_incidents"]), is_admin=False))

            # Resolved webhook updates incident cleanly & ack/clear works
            res_body = json.dumps({
                "status": "resolved",
                "alerts": [{
                    "status": "resolved",
                    "fingerprint": "fp123",
                    "labels": {"alertname": "ContainerDown", "container": "frigate"},
                }],
            }).encode("utf-8")
            c_res, _ = await ws_mod.process_sentinel_grafana_post(hass, f"Bearer {token}", res_body)
            self.assertEqual(c_res, 200)
            self.assertEqual(st.data["sentinel_incidents"][0]["status"], "resolved")

            await ws_mod.ws_ack_sentinel_incident(hass, admin_conn, {"id": 2, "clear_resolved": True})
            self.assertEqual(st.data["sentinel_incidents"], [])

            kid_conn = FakeConn(admin=False)
            await ws_mod.ws_configure_sentinel(hass, kid_conn, {"id": 3, "action": "test"})
            self.assertEqual(kid_conn.errors[-1][1], "unauthorized")

        asyncio.run(_run_sentinel())

    def test_promise_created_at_and_thermostat_cooldown_and_climate_sw_on(self):
        self.assertFalse(
            brain_mod.is_promise_due({"trigger_kind": "sunset", "createdAt": 100_000}, {"sun.sun": {"state": "below_horizon"}}, now_ms=120_000)
        )
        self.assertTrue(
            brain_mod.is_promise_due({"trigger_kind": "sunset", "created_at": 100_000}, {"sun.sun": {"state": "below_horizon"}}, now_ms=170_000)
        )
        cfg = {"enabled": True, "switch_entity_id": "climate.den", "target_temp_c": 21.0, "hysteresis_c": 0.5, "mode": "heat"}
        self.assertIsNone(brain_mod.evaluate_thermostat(cfg, "off", None, 18.0, now_sec=1_500.0, cooldown_until_sec=2_000.0))
        self.assertEqual(brain_mod.evaluate_thermostat(cfg, "cool", 1000.0, None, now_sec=2_500.0, cooldown_until_sec=2_000.0), "turn_off")


if __name__ == "__main__":
    unittest.main()
