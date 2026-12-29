"""Unit tests for Wave 3 (Tap-to-Enter Magic Pass) and Wave 4 (House Memory Black Box & Energy MPC)."""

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

    load("const")
    load("brain")
    ea = load("energy_arbiter")
    load("light_schedules")
    load("tv_rooms")
    mp = load("magic_pass")
    store = load("store")
    ledger = load("ledger")
    return mp, store, ledger, ea


mp_mod, store_mod, ledger_mod, ea_mod = _load_modules()


class Wave3AndWave4BrainTests(unittest.TestCase):
    def test_magic_pass_issue_verify_guardrails_xss_and_redaction(self):
        st = store_mod.HouseControlState({})
        now = 1_700_000_000_000
        rec, tok = st.issue_magic_pass(
            {
                "role": "sitter",
                "label": "<script>alert(1)</script>Sitter",
                "area_ids": ["living", "kids"],
                "temp_min_c": 19.0,
                "temp_max_c": 23.0,
                "duration_hours": 4,
                "wifi_ssid": "OakridgeGuest",
                "wifi_password": "secret-password",
                "welcome_note": "<b>Hi</b>",
            },
            now_ms=now,
        )
        secret_hex = st.data["magic_pass_secret_hex"]

        # Secret and Wi-Fi password must never leak in admin or non-admin state snapshots
        admin_snap = store_mod.sanitize_state_for_user(st.data, is_admin=True)
        member_snap = store_mod.sanitize_state_for_user(st.data, is_admin=False)
        self.assertNotIn("magic_pass_secret_hex", admin_snap)
        self.assertNotIn("magic_passes", member_snap)
        self.assertNotIn("wifi_password", admin_snap["magic_passes"][0])

        # Valid token verifies; tampered or expired fails closed
        ok_rec, err = mp_mod.verify_magic_pass(secret_hex, st.data["magic_passes"], tok, now_ms=now + 60_000)
        self.assertIsNotNone(ok_rec, err)
        self.assertIsNone(mp_mod.verify_magic_pass(secret_hex, st.data["magic_passes"], tok + "x", now_ms=now)[0])
        self.assertIsNone(mp_mod.verify_magic_pass(secret_hex, st.data["magic_passes"], tok, now_ms=now + 5 * 3_600_000)[0])

        # Strict domain/room/climate clamping guardrails
        self.assertFalse(mp_mod.authorize_magic_pass_action(ok_rec, "lock", "unlock", "lock.front", {}, "living")[0])
        self.assertFalse(mp_mod.authorize_magic_pass_action(ok_rec, "alarm_control_panel", "alarm_disarm", "alarm_control_panel.home", {}, "living")[0])
        self.assertFalse(mp_mod.authorize_magic_pass_action(ok_rec, "light", "turn_on", "light.master", {}, "master")[0])
        self.assertFalse(mp_mod.authorize_magic_pass_action(ok_rec, "light", "turn_on", "light.unknown", {}, None)[0])

        ok_temp, safe_data, _ = mp_mod.authorize_magic_pass_action(ok_rec, "climate", "set_temperature", "climate.living", {"temperature": 31.0}, "living")
        self.assertTrue(ok_temp)
        self.assertEqual(safe_data["temperature"], 23.0)

        ok_vol, safe_vol, _ = mp_mod.authorize_magic_pass_action(ok_rec, "media_player", "volume_set", "media_player.living", {"volume_level": 0.99}, "living")
        self.assertTrue(ok_vol)
        self.assertEqual(safe_vol["volume_level"], 0.75)

        # XSS escaping in rendered portal HTML
        html_out = mp_mod.render_magic_pass_html(ok_rec, [{"entity_id": "light.living", "name": "<img>Lamp", "state": "on"}], tok, "Oak<ridge>")
        self.assertNotIn("<script>alert(1)</script>", html_out)
        self.assertIn("&lt;script&gt;", html_out)
        self.assertIn("Kids are asleep", html_out)

        # Checkout revokes and prevents reuse
        st.mark_magic_pass_checkout(rec["pass_id"], now_ms=now + 120_000)
        self.assertIsNone(mp_mod.verify_magic_pass(secret_hex, st.data["magic_passes"], tok, now_ms=now + 121_000)[0])

    def test_ledger_causality_search_and_while_you_were_out(self):
        led = ledger_mod.EventLedger(":memory:", max_rows=100, max_age_days=7)
        try:
            now = 1_700_000_000_000
            led.append("automation", "Motion Hall", "binary_sensor.hall", "on", ts_ms=now - 5_000, context_id="ctx-1")
            led.append("command", "Lighting Rule", "light.hall", "confirmed", ts_ms=now - 3_000, context_id="ctx-2", parent_id="ctx-1", detail={"note": "evening welcome"})
            led.append("command", "Sam", "climate.bedroom", "ok", ts_ms=now - 1_000, detail={"note": "sleep mode"})

            exp = led.explain_entity("light.hall")
            self.assertEqual(len(exp["causal_chain"]), 2)
            self.assertEqual(exp["causal_chain"][0]["entity_id"], "binary_sensor.hall")
            self.assertEqual(exp["causal_chain"][1]["entity_id"], "light.hall")

            hits = led.search("evening welcome")
            self.assertEqual(len(hits), 1)
            self.assertEqual(hits[0]["entity_id"], "light.hall")

            story = led.while_you_were_out(now - 4_000)
            self.assertEqual([e["entity_id"] for e in story], ["light.hall", "climate.bedroom"])
        finally:
            led.close()

    def test_energy_rc_thermal_envelope_48step_mpc_and_14d_replay(self):
        samples = [
            {"indoor_c": 20.0, "outdoor_c": 30.0, "next_indoor_c": 20.5, "hvac_kw": 0.0, "dt_hours": 0.5},
            {"indoor_c": 24.0, "outdoor_c": 30.0, "next_indoor_c": 23.0, "hvac_kw": 2.0, "dt_hours": 0.5},
        ]
        env = ea_mod.estimate_rc_thermal_envelope(samples)
        self.assertGreaterEqual(env["tau_hours"], 2.0)
        self.assertGreaterEqual(env["gain_c_per_kw"], 0.2)

        tariffs = [0.45 if 30 <= i <= 40 else 0.16 for i in range(48)]
        solar = [4.2 if 16 <= i <= 32 else 0.0 for i in range(48)]
        plan = ea_mod.plan_energy_mpc_48step({
            "tariff_by_slot": tariffs,
            "solar_kw_by_slot": solar,
            "fuse_limit_w": 10_000.0,
            "battery_capacity_kwh": 13.5,
            "battery_soc_kwh": 4.0,
            "ev_target_kwh": 10.0,
            "ev_depart_slot": 16,
            "tau_hours": env["tau_hours"],
            "gain_c_per_kw": env["gain_c_per_kw"],
        })
        self.assertEqual(len(plan["slots"]), 48)
        self.assertTrue(all(s["grid_kw"] <= 10.01 for s in plan["slots"]))
        self.assertTrue(any(s["mode"] == "peak_discharge" for s in plan["slots"]))
        self.assertGreater(plan["projected_savings"], 0.0)

        daily = [{"import_kwh": 8.0, "export_kwh": 5.0, "shifted_kwh": 4.0} for _ in range(10)]
        replay = ea_mod.replay_counterfactual_14d(daily, {"peak_rate": 0.45, "off_peak_rate": 0.16, "export_rate": 0.07, "daily_supply": 1.0})
        self.assertTrue(replay["has_enough_data"])
        self.assertGreater(replay["saved_amount"], 0.0)


if __name__ == "__main__":
    unittest.main()
