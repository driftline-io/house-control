"""Unit tests for House Control lux calibration, backup, repairs & presence fusion (Items 1-5)."""

import asyncio
import json
import pathlib
import py_compile
import sys
import types
import unittest

COMP_DIR = (
    pathlib.Path(__file__).resolve().parent.parent
    / "custom_components"
    / "house_control"
)

if "house_control_test_pkg" not in sys.modules:
    import test_house_control_brain  # noqa: F401 - registers house_control_test_pkg & HA stubs

from test_house_control_brain import _load_pkg_module, _load_ws_module, const, push_hub_mod, store_mod

panel_state_mod = _load_pkg_module("panel_state")
presence_mod = _load_pkg_module("presence")
repairs_mod = _load_pkg_module("repairs")
ws_mod = _load_ws_module()


class PresenceAndLuxFeaturesTests(unittest.TestCase):
    def test_item1_seven_day_lux_auto_calibration_and_ws(self):
        short = panel_state_mod.calibrate_lux_thresholds([2.0, 5.0, 10.0])
        self.assertFalse(short["ok"])
        self.assertEqual(short["reason"], "insufficient_history")

        # Realistic 7-day night/day readings
        samples = [1.0, 1.5, 2.0, 2.5, 3.0, 12.0, 18.0, 25.0, 42.0, 65.0, 80.0, 110.0]
        cal = panel_state_mod.calibrate_lux_thresholds(samples)
        self.assertTrue(cal["ok"])
        self.assertEqual(cal["sample_count"], 12)
        self.assertGreaterEqual(cal["enter_below_lux"], 5.0)
        self.assertLessEqual(cal["enter_below_lux"], 15.0)
        self.assertGreaterEqual(cal["exit_above_lux"], cal["enter_below_lux"] + 3.0)

        class FakeConn:
            def __init__(self, admin=True):
                self.user = types.SimpleNamespace(is_admin=admin, name="Admin")
                self.results = []
                self.errors = []

            def send_result(self, mid, res):
                self.results.append((mid, res))

            def send_error(self, mid, code, msg):
                self.errors.append((mid, code, msg))

        async def _run():
            conn = FakeConn(admin=True)
            await ws_mod.ws_calibrate_panel_lux(
                types.SimpleNamespace(data={}),
                conn,
                {"id": 1, "entity_id": "sensor.living_illuminance", "samples": samples},
            )
            res = conn.results[-1][1]
            self.assertTrue(res["ok"])
            self.assertEqual(res["entity_id"], "sensor.living_illuminance")
            self.assertEqual(res["enter_below_lux"], cal["enter_below_lux"])

        asyncio.run(_run())

    def test_item2_repairs_audit_detects_redacts_and_clears(self):
        state_data = {
            "promises": [
                {"id": "p1", "title": "Night lock", "domain": "lock", "service": "lock", "entity_id": "lock.missing_front"}
            ],
            "thermostats": [
                {"id": "t1", "name": "Hall Heater", "enabled": True, "switch_entity_id": "switch.ok", "temp_sensor_entity_id": "sensor.missing_temp"}
            ],
            "light_schedules": [
                {"id": "s1", "name": "Porch Bearer secret123", "enabled": True, "target_entities": ["light.gone"]}
            ],
            "energy_watch": {"price_entity_id": "sensor.missing_price"},
            "presence_config": {"areas": [{"area_id": "dead_area", "area_name": "Sunroom", "sensor_entity_ids": ["binary_sensor.gone_motion"]}]},
            "wall_panels": {
                "kitchen": {"name": "Kitchen Tab", "updated_at_ms": 1_000_000},
            },
        }
        issues = repairs_mod.find_repair_issues(
            state_data,
            entity_ids={"switch.ok"},
            area_ids={"living"},
            now_ms=100_000_000,
        )
        ids = {i["issue_id"] for i in issues}
        self.assertTrue(any("missing_promise_p1" in i for i in ids))
        self.assertTrue(any("missing_thermostat" in i for i in ids))
        self.assertTrue(any("missing_schedule" in i for i in ids))
        self.assertTrue(any("missing_energy" in i for i in ids))
        self.assertTrue(any("missing_presence_area" in i for i in ids))
        self.assertTrue(any("stale_wall_panel_kitchen" in i for i in ids))
        self.assertFalse(any("secret123" in i["summary"] for i in issues))

        # Fixed state clears all issues
        clean_issues = repairs_mod.find_repair_issues(
            {"promises": [], "thermostats": [], "light_schedules": [], "energy_watch": {}, "wall_panels": {"kitchen": {"updated_at_ms": 99_999_000}}},
            entity_ids={"switch.ok"},
            area_ids={"living"},
            now_ms=100_000_000,
        )
        self.assertEqual(clean_issues, [])

    def test_item3_portable_backup_export_restore_and_guards(self):
        st = store_mod.HouseControlState()
        st.update_shared_config({"homeName": "Oakridge"}, now_ms=100)
        st.set_sentinel_secret_sha256("deadbeef" * 8, now_ms=101)
        st.sync_promises([{"id": "p1", "domain": "light", "service": "turn_off", "entityId": "light.hall"}], now_ms=102)
        st.configure_presence({"areas": [{"area_id": "kitchen", "mode": "weighted", "threshold_pct": 55}]}, now_ms=103)

        backup = st.export_backup(now_ms=500)
        self.assertEqual(backup["schema"], store_mod.PORTABLE_BACKUP_SCHEMA)
        self.assertNotIn("sentinel_secret_sha256", json.dumps(backup))
        self.assertEqual(backup["shared_config"]["homeName"], "Oakridge")

        # Reject invalid schema, leaked secret keys, and disallowed promise domains
        st2 = store_mod.HouseControlState()
        with self.assertRaises(ValueError):
            st2.restore_backup({"schema": "wrong.v0"})
        with self.assertRaises(ValueError):
            st2.restore_backup({**backup, "shared_config": {"api_token": "leak"}})
        with self.assertRaises(ValueError):
            st2.restore_backup({**backup, "promises": [{"domain": "shell_command", "service": "run"}]})

        changed = st2.restore_backup(backup, now_ms=600)
        self.assertIn("promises", changed)
        self.assertEqual(st2.data["shared_config"]["homeName"], "Oakridge")
        self.assertEqual(st2.data["presence_config"]["areas"][0]["threshold_pct"], 55)

    def test_item4_carry_arbitration_smart_targets_and_handoff(self):
        # Unplugged wearable beats unplugged phone and charging phone
        winner = presence_mod.arbitrate_person_devices([
            {"device_id": "phone", "device_kind": "unplugged_phone", "is_charging": True, "area_id": "bedroom", "confidence_pct": 95, "last_updated_ms": 2000},
            {"device_id": "watch", "device_kind": "unplugged_wearable", "is_charging": False, "area_id": "kitchen", "confidence_pct": 80, "last_updated_ms": 1500},
            {"device_id": "tag", "device_kind": "ble_tag", "is_charging": False, "area_id": "study", "confidence_pct": 90, "last_updated_ms": 1900},
        ])
        self.assertEqual(winner["device_id"], "watch")
        self.assertEqual(winner["area_id"], "kitchen")

        resolved = presence_mod.resolve_smart_targets(
            people_state={"person.alex": {"area_id": "kitchen"}, "person.sam": {"area_id": "nursery"}},
            areas_state={"living": {"occupied": True}, "kitchen": {"occupied": False}},
            speakers_by_area={"living": ["media_player.living"], "kitchen": ["media_player.kitchen"], "nursery": ["media_player.nursery"]},
            target_people=["person.alex", "person.sam"],
            use_occupied_areas=True,
            muted_areas={"nursery"},
        )
        self.assertEqual(resolved["speaker_ids"], ["media_player.living", "media_player.kitchen"])
        self.assertEqual(resolved["person_areas"], {"person.alex": "kitchen"})

        waiting = presence_mod.evaluate_audio_handoff(
            enabled=True, carried_area_id="kitchen", dwell_started_ms=10_000, dwell_sec=8,
            now_ms=15_000, last_handoff_ms=0, cooldown_sec=45,
            active_source_player_id="media_player.living", active_source_area_id="living",
            target_player_id="media_player.kitchen",
        )
        self.assertFalse(waiting["should_handoff"])

        ready = presence_mod.evaluate_audio_handoff(
            enabled=True, carried_area_id="kitchen", dwell_started_ms=10_000, dwell_sec=8,
            now_ms=20_000, last_handoff_ms=0, cooldown_sec=45,
            active_source_player_id="media_player.living", active_source_area_id="living",
            target_player_id="media_player.kitchen", target_area_occupied=True, use_transfer_queue=True,
        )
        self.assertTrue(ready["should_handoff"])
        self.assertEqual(ready["service"], "music_assistant.transfer_queue")

    def test_item5_ble_filter_fusion_hysteresis_and_non_admin_privacy(self):
        # Filters unanchored Find My (0x004C/0x12) & Google FMDN (0xFEAA/0x40), accepts IRK & companion TX presets
        self.assertFalse(presence_mod.classify_ble_advertisement(manufacturer_id=0x004C, payload_type=0x12)["accepted"])
        self.assertFalse(presence_mod.classify_ble_advertisement(service_uuid="feaa", frame_type=0x40)["accepted"])
        comp = presence_mod.classify_ble_advertisement(source_entity_id="sensor.alex_ble_transmitter", tx_power_preset="ultralow")
        self.assertTrue(comp["accepted"])
        self.assertEqual(comp["ref_tx_dbm"], -81.0)
        irk_ad = presence_mod.classify_ble_advertisement(irk="irk:00112233445566778899aabbccddeeff")
        self.assertTrue(irk_ad["accepted"])
        self.assertEqual(irk_ad["normalized_id"], "irk:00112233445566778899aabbccddeeff")

        # Anti-feedback: ignores house_control binary sensors; ble_and_sensor fails closed
        occ = presence_mod.evaluate_area_occupancy(
            "study",
            mode="ble_and_sensor",
            threshold_pct=50,
            ble_confidence_pct=82,
            binary_sensors=[
                {"entity_id": "binary_sensor.house_control_study_occupancy", "state": "on", "device_class": "occupancy"},
                {"entity_id": "binary_sensor.study_motion", "state": "off", "device_class": "motion"},
            ],
        )
        self.assertFalse(occ["occupied"])
        self.assertEqual(occ["sensor_count"], 1)

        # Full ingest pipeline + non-admin scoping (rooms stay visible; IRKs & BLE device IDs stripped)
        st = store_mod.HouseControlState()
        st.configure_presence(
            {
                "areas": [
                    {
                        "area_id": "kitchen",
                        "area_name": "Kitchen",
                        "floor": 1,
                        "mode": "weighted",
                        "threshold_pct": 50,
                        "sensor_entity_ids": ["binary_sensor.kitchen_motion", "binary_sensor.house_control_kitchen_occupancy"],
                        "spots": [{"scanner_kitchen": -54.0, "scanner_living": -76.0}],
                    },
                    {
                        "area_id": "upstairs",
                        "area_name": "Upstairs",
                        "floor": 2,
                        "mode": "ble_only",
                        "threshold_pct": 60,
                        "spots": [{"scanner_upstairs": -56.0}],
                    },
                ],
                "devices": [
                    {
                        "device_id": "alex_watch",
                        "person_id": "person.alex",
                        "person_name": "Alex",
                        "device_kind": "unplugged_wearable",
                        "irk": "00112233445566778899aabbccddeeff",
                    }
                ],
                "scanners": {
                    "scanner_kitchen": {"area_id": "kitchen", "floor": 1, "antenna_trim_db": 2.0},
                    "scanner_living": {"area_id": "living", "floor": 1, "antenna_trim_db": 0.0},
                    "scanner_upstairs": {"area_id": "upstairs", "floor": 2, "antenna_trim_db": 0.0},
                },
            },
            now_ms=1_000,
        )
        ha_states = {
            "binary_sensor.kitchen_motion": {"state": "on", "attributes": {"device_class": "motion"}},
            "binary_sensor.house_control_kitchen_occupancy": {"state": "off", "attributes": {"device_class": "occupancy"}},
        }
        p_state, filtered = st.ingest_ble_sightings(
            [
                {"scanner_id": "scanner_kitchen", "irk": "00112233445566778899aabbccddeeff", "rssi": -56, "timestamp_ms": 2_000},
                {"scanner_id": "scanner_living", "irk": "00112233445566778899aabbccddeeff", "rssi": -75, "timestamp_ms": 2_100},
                {"scanner_id": "scanner_kitchen", "manufacturer_id": 0x004C, "payload_type": 0x12, "rssi": -50, "timestamp_ms": 2_200},
            ],
            ha_states=ha_states,
            now_ms=2_300,
        )
        self.assertEqual(len(filtered), 1)
        self.assertEqual(p_state["people"]["person.alex"]["area_id"], "kitchen")
        self.assertTrue(p_state["areas"]["kitchen"]["occupied"])
        self.assertIn("Alex", p_state["areas"]["kitchen"]["occupants"])

        non_admin = store_mod.sanitize_state_for_user(st.data, is_admin=False)
        self.assertNotIn("presence_config", non_admin)
        self.assertNotIn("carried_device", non_admin["presence_state"]["people"]["person.alex"])
        self.assertEqual(non_admin["presence_state"]["people"]["person.alex"]["area_id"], "kitchen")

        # Compile all integration .py files cleanly
        for py in COMP_DIR.glob("*.py"):
            py_compile.compile(str(py), doraise=True)


if __name__ == "__main__":
    unittest.main()
