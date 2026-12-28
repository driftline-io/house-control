"""Unit tests for House Control light schedules (#1-7) & fusewatch energy insights (#1-4)."""

from datetime import datetime
import pathlib
import sys
import unittest
from zoneinfo import ZoneInfo

TESTS_DIR = pathlib.Path(__file__).resolve().parent
PKG_DIR = TESTS_DIR.parent / "custom_components" / "house_control"
sys.path.insert(0, str(TESTS_DIR))

from test_house_control_brain import _load_pkg_module  # noqa: E402

ls = _load_pkg_module("light_schedules")
ew = _load_pkg_module("energy_watch")
st = _load_pkg_module("store")
ph = _load_pkg_module("push_hub")


class LightSchedulesAndEnergyWatchTests(unittest.TestCase):
    def test_sun_clamps_overnight_skip_and_dst_fold(self) -> None:
        sched = ls.normalize_light_schedule(
            {
                "id": "porch",
                "name": "Porch",
                "days": [6],
                "start": {"kind": "SUNSET", "sunOffsetMin": -240, "notBeforeMinutes": 16 * 60 + 30},
                "autoOff": {"kind": "FIXED", "hour": 6, "minute": 0},
                "floorIds": ["ground"],
                "excludeEntityIds": ["light.porch_strip"],
                "transition": {"smooth": True, "durationSec": 600},
            }
        )
        start_m, off_m, overnight = ls.resolve_daily_window(sched, sunrise_min=390, sunset_min=1080)
        self.assertEqual(start_m, 990)  # clamped -180 -> 15:00 -> Not Before 16:30
        self.assertEqual(off_m, 360)
        self.assertTrue(overnight)
        self.assertEqual(ls.recommended_skip_mode(150, (start_m, off_m, overnight), True), "off_only")
        self.assertEqual(ls.recommended_skip_mode(800, (start_m, off_m, overnight), True), "cycle")

        # DST fall-back fold == 1 detection
        tz = ZoneInfo("America/New_York")
        first_130 = datetime(2026, 11, 1, 1, 30, tzinfo=tz, fold=0)
        second_130 = datetime(2026, 11, 1, 1, 30, tzinfo=tz, fold=1)
        self.assertFalse(ls.is_dst_repeated_fold(first_130))
        self.assertTrue(ls.is_dst_repeated_fold(second_130))

    def test_floor_area_conflict_ring_gamma_and_rescue(self) -> None:
        candidates = [
            {"entity_id": "light.hall", "area_id": "foyer", "is_group_wrapper": False, "is_switch_as_light": False, "supported_features": 32, "min_color_temp_kelvin": 2200, "max_color_temp_kelvin": 4000},
            {"entity_id": "light.all_downstairs", "area_id": "foyer", "is_group_wrapper": True, "is_switch_as_light": False},
            {"entity_id": "light.closet_relay", "area_id": "foyer", "is_group_wrapper": False, "is_switch_as_light": True},
        ]
        floors = {"foyer": "ground"}
        r1 = ls.normalize_light_schedule({"id": "r1", "name": "Evening", "days": [6], "start": {"hour": 22, "minute": 0}, "autoOff": {"hour": 2, "minute": 0}, "floorIds": ["ground"]})
        r2 = ls.normalize_light_schedule({"id": "r2", "name": "Early", "days": [0], "start": {"hour": 1, "minute": 0}, "autoOff": {"hour": 3, "minute": 0}, "areaIds": ["foyer"]})

        targets = ls.resolve_target_entities(r1, candidates, floors)
        self.assertEqual([t["entity_id"] for t in targets], ["light.hall"])
        self.assertEqual(ls.clamp_kelvin_for_bulb(6000, targets[0]), 4000)
        self.assertTrue(ls.supports_transition(32))

        conflicts = ls.detect_conflicts([r1, r2], candidates, floors)
        self.assertEqual(len(conflicts), 1)
        self.assertEqual(conflicts[0]["overlap_minutes"], 60)

        steps = ls.build_fade_steps(80, 0, 120)
        self.assertTrue(steps[-1]["omit_transition_on_off"])
        self.assertTrue(ls.detect_manual_override(50, True, 75))
        self.assertFalse(ls.detect_manual_override(50, True, 55))

        snap = ls.capture_rescue_snapshot("light.hall", "on", {"brightness": 128, "color_mode": "color_temp", "color_temp_kelvin": 2700}, 1000)
        assert snap is not None
        snap["off_at_ms"] = 2000
        self.assertFalse(ls.should_apply_rescue(snap, 4500))  # <5s off dwell rejected
        self.assertTrue(ls.should_apply_rescue(snap, 9000))
        self.assertTrue(ls.should_cancel_rescue_for_call({"brightness_pct": 40}))

    def test_vacation_jitter_and_fusewatch_modules(self) -> None:
        a = ls.apply_paired_vacation_jitter(18 * 60, 22 * 60, 45, "porch", "2026-12-28")
        b = ls.apply_paired_vacation_jitter(18 * 60, 22 * 60, 45, "porch", "2026-12-28")
        self.assertEqual(a, b)
        self.assertGreaterEqual(a[1], a[0] + 10)

        fresh = ew.evaluate_fuse_headroom(
            [{"name": "L1", "amp": 23.0, "watt": 5290}, {"name": "L2", "amp": 5.0, "watt": -1150}],
            25.0,
            protection_active=True,
            measured_at_ms=500000,
            now_ms=600000,
        )
        self.assertFalse(fresh["stale"])
        self.assertTrue(fresh["guarded"])
        self.assertEqual(fresh["phases"][0]["level"], "full")
        self.assertTrue(fresh["phases"][1]["feeding_to_grid"])

        gm = ew.evaluate_good_moment(
            [{"start_ts": 0, "duration_sec": 900, "buy_price": -0.02}],
            now_sec=120,
            cheap_threshold=0.05,
            previous_was_good=False,
            previous_was_available=False,
        )
        self.assertTrue(gm["is_good_now"])
        self.assertFalse(gm["trigger_rising_edge"])

        m = ew.record_meter_reading(None, "sensor.grid", 0, 100.0)
        m = ew.record_meter_reading(m, "sensor.grid", 900, 102.0)
        m = ew.record_meter_reading(m, "sensor.grid", 1800, 1.0)  # meter reset
        cost = ew.summarize_day_cost([m], [], {0: 0.30, 900: 0.30}, {}, 0, 86400, 1800, fixed_daily=1.0)
        self.assertTrue(cost["approximate"])
        self.assertAlmostEqual(cost["total_cost"], 1.6, places=2)

    def test_store_and_push_hub_non_admin_scoping(self) -> None:
        state = st.HouseControlState()
        state.sync_light_schedules([{"id": "s1", "name": "Porch"}])
        state.update_energy_watch({"fuse_amps": 25})
        admin_snap = st.sanitize_state_for_user(state.data, is_admin=True)
        guest_snap = st.sanitize_state_for_user(state.data, is_admin=False)
        self.assertEqual(len(admin_snap["light_schedules"]), 1)
        self.assertEqual(guest_snap["light_schedules"], [])
        self.assertEqual(guest_snap["energy_watch"], {"fuse_amps": 25})
        delta = ph.build_delta_event(state.data, ["light_schedules", "energy_watch"])
        self.assertIsNotNone(st.sanitize_delta_for_user(delta, is_admin=False))
        self.assertEqual(st.sanitize_delta_for_user(delta, is_admin=False)["changed"], ["energy_watch"])
