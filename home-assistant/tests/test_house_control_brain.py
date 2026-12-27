"""Unit tests for the House Control HA custom integration brain & store."""

import importlib.util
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


if __name__ == "__main__":
    unittest.main()
