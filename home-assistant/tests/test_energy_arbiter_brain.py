"""Tests for energy arbiter, PV health, load shedding, timed commands, and store sanitization."""

from __future__ import annotations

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
    mods = {}
    for mod in ("const", "energy_arbiter", "tv_rooms", "store"):
        full = f"{pkg_name}.{mod}"
        if full in sys.modules:
            mods[mod] = sys.modules[full]
            continue
        spec = importlib.util.spec_from_file_location(full, HC_DIR / f"{mod}.py")
        module = importlib.util.module_from_spec(spec)
        sys.modules[full] = module
        spec.loader.exec_module(module)
        mods[mod] = module
    return mods["energy_arbiter"], mods["store"]


ea, hc_store = _load_modules()


class EnergyArbiterBrainTests(unittest.TestCase):
    def test_battery_plausibility_and_arbiter_priority(self):
        s0 = ea.evaluate_battery_plausibility(5000.0, 0.0, 0.0, 500.0, None, 1_000, 1_000, 1_000)
        self.assertFalse(s0["refused"])
        s1 = ea.evaluate_battery_plausibility(5000.0, 0.0, 0.0, 500.0, None, 125_000, 125_000, 125_000, s0)
        self.assertTrue(s1["refused"])
        self.assertIsNone(ea.compute_arbiter_balance_w(-2000.0, 5000.0, has_battery=True, battery_refused=True))

        cfg = {
            "enabled": True,
            "priority_order": ["switch.pool", ea.BATTERY_PRIORITY_ID, "switch.ev"],
            "loads": [
                {"entity_id": "switch.pool", "name": "Pool", "nominal_watts": 1000.0, "enabled": True},
                {"entity_id": "switch.ev", "name": "EV", "nominal_watts": 2000.0, "enabled": True},
            ],
            "engage_margin_w": 100.0,
            "engage_hold_sec": 0,
            "release_hold_sec": 0,
        }
        snap = {
            "now_ms": 10_000,
            "grid_import_w": -1500.0,
            "grid_measured_at_ms": 10_000,
            "has_battery": True,
            "battery_charge_w": 1000.0,
            "battery_measured_at_ms": 10_000,
            "load_on_by_entity": {"switch.pool": False, "switch.ev": False},
            "load_online_by_entity": {"switch.pool": True, "switch.ev": True},
        }
        st, actions = ea.evaluate_surplus_arbiter(cfg, snap)
        self.assertEqual(len(actions), 1)
        self.assertEqual(actions[0]["entity_id"], "switch.pool")
        self.assertTrue(actions[0]["turn_on"])

        # Stale grid meter revokes granted load
        stale_snap = {**snap, "now_ms": 500_000, "grid_import_w": None}
        st2, actions2 = ea.evaluate_surplus_arbiter(cfg, stale_snap, st)
        self.assertTrue(st2["meter_stale"])
        self.assertTrue(any(a["entity_id"] == "switch.pool" and not a["turn_on"] for a in actions2))

    def test_pv_health_and_load_shedding_and_open_window(self):
        ratio = ea.compute_daily_clear_sky_ratio(
            "2026-10-01",
            [{"local_hour": h, "production_wh": 800.0, "poa_irradiance_wh_m2": 800.0, "direct_beam_fraction": 0.9} for h in range(10, 15)],
        )
        self.assertIsNotNone(ratio)
        base = [{"date_iso": f"2026-09-{d:02d}", "ratio": 1.0, "qualifying_hours": 5, "total_production_wh": 4000.0} for d in range(1, 31)]
        healthy = ea.evaluate_pv_health(base)
        self.assertFalse(healthy["alert_active"])
        low = base + [
            {"date_iso": "2026-10-01", "ratio": 0.72, "qualifying_hours": 5, "total_production_wh": 2880.0},
            {"date_iso": "2026-10-02", "ratio": 0.71, "qualifying_hours": 5, "total_production_wh": 2840.0},
            {"date_iso": "2026-10-03", "ratio": 0.70, "qualifying_hours": 5, "total_production_wh": 2800.0},
        ]
        alert = ea.evaluate_pv_health(low, None, healthy)
        self.assertTrue(alert["alert_active"])
        self.assertAlmostEqual(alert["frozen_alert_ratio"], 1.0, places=3)

        shed_cfg = {"enabled": True, "subscribed_power_w": 10000.0, "shed_threshold_pct": 90, "restore_threshold_pct": 75, "priority_entity_ids": ["switch.dryer"]}
        holds, cmds = ea.evaluate_load_shedding(shed_cfg, 9500.0, 10_000, {}, {"switch.dryer": {"on": True, "mode": "on"}})
        self.assertIn("switch.dryer", holds)
        self.assertFalse(cmds[0]["restore"])
        holds2, cmds2 = ea.evaluate_load_shedding(shed_cfg, 7000.0, 20_000, holds, {"switch.dryer": {"on": False, "mode": "off"}})
        self.assertEqual(holds2, {})
        self.assertTrue(cmds2[0]["restore"])

        win_rules = [{"area_id": "living", "area_name": "Living Room", "contact_entity_ids": ["binary_sensor.win"], "climate_entity_ids": ["climate.living"], "delay_sec": 60, "enabled": True}]
        wh1, wc1 = ea.evaluate_open_window_holds(win_rules, {"binary_sensor.win": 0}, 65_000, {}, {"climate.living": {"mode": "cool", "temp_c": 22.0}})
        self.assertIn("climate.living", wh1)
        self.assertFalse(wc1[0]["restore"])
        wh2, wc2 = ea.evaluate_open_window_holds(win_rules, {}, 90_000, wh1, {"climate.living": {"mode": "off", "temp_c": 22.0}})
        self.assertEqual(wh2, {})
        self.assertTrue(wc2[0]["restore"])

    def test_store_mutators_timed_commands_and_non_admin_sanitization(self):
        state = hc_store.HouseControlState()
        state.configure_surplus_arbiter({"enabled": True, "loads": [{"entity_id": "switch.ev", "nominal_watts": 2000}]}, now_ms=1000)
        for d in range(1, 31):
            state.record_pv_day({"date_iso": f"2026-09-{d:02d}", "ratio": 1.0, "qualifying_hours": 5, "total_production_wh": 4000.0}, now_ms=2000 + d)
        state.reset_pv_baseline("2026-09-30", now_ms=3000)
        state.configure_load_shedding({"enabled": True, "priority_entity_ids": ["switch.dryer"]}, now_ms=4000)
        state.configure_comfort_profiles([{"id": "home", "name": "Home"}, {"id": "eco", "name": "Eco"}], now_ms=5000)

        entry = state.arm_timed_command(
            {"entity_id": "switch.pump", "domain": "switch", "action_service": "turn_on", "revert_service": "turn_off", "duration_sec": 60},
            actor="Jordan",
            now_ms=10_000,
        )
        self.assertEqual(entry["entity_id"], "switch.pump")
        self.assertEqual(state.pop_due_timed_commands(now_ms=20_000), [])
        due = state.pop_due_timed_commands(now_ms=80_000)
        self.assertEqual(len(due), 1)
        self.assertEqual(due[0]["revert_service"], "turn_off")

        non_admin = hc_store.sanitize_state_for_user(state.data, is_admin=False)
        self.assertEqual(non_admin["pv_health"]["daily_ratios"], [])
        self.assertEqual(non_admin["load_shedding"]["journal"], [])
        self.assertEqual(non_admin["load_shedding"]["config"].get("priority_entity_ids"), None)
        self.assertTrue(non_admin["surplus_arbiter"]["config"]["enabled"])

    def test_hardening_timed_allowlist_arbiter_nan_discharge_and_window_aggregation(self):
        # Padded/uppercase entity_id normalized; invalid entity IDs and unsafe services rejected
        norm = ea.normalize_timed_command(
            {"entity_id": "  SWITCH.Pool_Pump ", "action_service": "turn_on", "revert_service": "turn_off", "duration_sec": 60},
            now_ms=1_000,
        )
        self.assertEqual(norm["entity_id"], "switch.pool_pump")
        for bad in (
            {"entity_id": "lock.front_door", "action_service": "unlock", "revert_service": "lock", "duration_sec": 60},
            {"entity_id": "switch.pump", "action_service": "reboot", "revert_service": "turn_off", "duration_sec": 60},
            {"entity_id": "bad entity id", "action_service": "turn_on", "revert_service": "turn_off", "duration_sec": 60},
        ):
            with self.assertRaises(ValueError):
                ea.normalize_timed_command(bad, now_ms=1_000)

        # Arbiter clears hold timers on meter_stale, ignores NaN live_w, and cascades battery discharge (< 0)
        cfg = {
            "enabled": True,
            "priority_order": ["switch.pool", ea.BATTERY_PRIORITY_ID, "switch.ev"],
            "loads": [
                {"entity_id": "switch.pool", "name": "Pool", "nominal_watts": 1000.0, "enabled": True},
                {"entity_id": "switch.ev", "name": "EV", "nominal_watts": 1500.0, "enabled": True},
            ],
            "engage_margin_w": 100.0,
            "engage_hold_sec": 60,
            "release_hold_sec": 60,
        }
        base_snap = {
            "now_ms": 10_000,
            "grid_import_w": -2000.0,
            "grid_measured_at_ms": 10_000,
            "has_battery": False,
            "load_on": {"switch.pool": False, "switch.ev": False},
        }
        st_pending, _ = ea.evaluate_surplus_arbiter(cfg, base_snap)
        self.assertIsNotNone(st_pending["load_states"]["switch.pool"].get("engage_eligible_since_ms"))
        st_stale, _ = ea.evaluate_surplus_arbiter(
            cfg, {**base_snap, "now_ms": 500_000, "grid_import_w": float("nan")}, st_pending
        )
        self.assertTrue(st_stale["meter_stale"])
        self.assertIsNone(st_stale["load_states"]["switch.pool"].get("engage_eligible_since_ms"))

        # Battery discharge (negative balance) still evaluates shedding cascade
        dis_cfg = {**cfg, "engage_hold_sec": 0, "release_hold_sec": 0}
        st_on = {"load_states": {"switch.pool": {"granted": True}, "switch.ev": {"granted": True}}}
        _, dis_actions = ea.evaluate_surplus_arbiter(
            dis_cfg,
            {
                "now_ms": 20_000,
                "grid_import_w": 1800.0,
                "grid_measured_at_ms": 20_000,
                "has_battery": True,
                "battery_charge_w": -1000.0,
                "battery_measured_at_ms": 20_000,
                "load_on": {"switch.pool": True, "switch.ev": True},
            },
            st_on,
        )
        self.assertTrue(any(not a["turn_on"] for a in dis_actions))

        # Open-window holds aggregate per HVAC entity across multiple rules (closing one window does not restore)
        rules = [
            {"area_id": "a1", "area_name": "North", "contact_entity_ids": ["binary_sensor.win1"], "climate_entity_ids": ["climate.main"], "delay_sec": 10, "enabled": True},
            {"area_id": "a2", "area_name": "South", "contact_entity_ids": ["binary_sensor.win2"], "climate_entity_ids": ["climate.main"], "delay_sec": 10, "enabled": True},
        ]
        wh, _ = ea.evaluate_open_window_holds(rules, {"binary_sensor.win1": 0, "binary_sensor.win2": 0}, 15_000, {}, {"climate.main": {"mode": "cool", "temp_c": 22.0}})
        self.assertIn("climate.main", wh)
        wh_still, cmds_still = ea.evaluate_open_window_holds(rules, {"binary_sensor.win2": 0}, 20_000, wh, {"climate.main": {"mode": "off", "temp_c": 22.0}})
        self.assertIn("climate.main", wh_still)
        self.assertEqual(cmds_still, [])
        wh_clear, cmds_clear = ea.evaluate_open_window_holds(rules, {}, 25_000, wh_still, {"climate.main": {"mode": "off", "temp_c": 22.0}})
        self.assertEqual(wh_clear, {})
        self.assertTrue(cmds_clear[0]["restore"])


if __name__ == "__main__":
    unittest.main()
