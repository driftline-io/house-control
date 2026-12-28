"""Tests for TV room bundles & playback truth features inside House Control HA integration."""

from __future__ import annotations

import asyncio
import importlib.util
from pathlib import Path
import sys
import types
import unittest

HC_DIR = Path(__file__).resolve().parents[1] / "custom_components" / "house_control"


def _load_hc_modules():
    # Load package cleanly with minimal HA stubs if homeassistant is absent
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
    for mod in ("const", "tv_rooms", "store", "repairs"):
        full = f"{pkg_name}.{mod}"
        if full in sys.modules:
            mods[mod] = sys.modules[full]
            continue
        spec = importlib.util.spec_from_file_location(full, HC_DIR / f"{mod}.py")
        module = importlib.util.module_from_spec(spec)
        sys.modules[full] = module
        spec.loader.exec_module(module)
        mods[mod] = module
    return mods["tv_rooms"], mods["store"], mods["repairs"]


tv_rooms, hc_store, hc_repairs = _load_hc_modules()


class TvRoomsFeaturesHaTests(unittest.TestCase):
    def test_power_truth_detects_streamer_awake_while_tv_off(self):
        room = {
            "room_id": "living",
            "name": "Living Room TV",
            "streamer_type": "apple_tv",
            "tv_entity": "media_player.living_oled",
            "streamer_media": "media_player.living_apple_tv",
            "power_mode": "hybrid",
        }
        truth = tv_rooms.tv_power_truth(
            room,
            {
                "media_player.living_oled": {"state": "off"},
                "media_player.living_apple_tv": {"state": "buffering"},
            },
        )
        self.assertFalse(truth["is_on"])
        self.assertEqual(truth["quality"], "observed")
        self.assertTrue(truth["streamer_awake_while_tv_off"])
        self.assertEqual(truth["status_label"], "TV off · Streamer awake")

    def test_apple_playback_guard_recovers_late_pause_twice_with_cooldown(self):
        guard = tv_rooms.ApplePlaybackGuard(monitor_seconds=10.0, resume_limit=2, resume_cooldown=6.0)
        self.assertEqual(guard.observe("playing", now=1.0, app_active=True), "wait")
        self.assertEqual(guard.observe("playing", now=2.0, app_active=True), "wait")
        self.assertEqual(guard.observe("paused", now=3.0, app_active=True), "wait")
        self.assertEqual(guard.observe("paused", now=4.0, app_active=True), "resume")
        # Immediate second pause inside 6s cooldown is held back
        self.assertEqual(guard.observe("paused", now=5.0, app_active=True), "wait")
        self.assertEqual(guard.observe("paused", now=6.0, app_active=True), "wait")
        # After cooldown elapses -> second recovery allowed
        self.assertEqual(guard.observe("paused", now=11.0, app_active=True), "resume")
        # Sustained playback beyond extended monitor window -> success
        self.assertEqual(guard.observe("playing", now=13.0, app_active=True), "wait")
        self.assertEqual(guard.observe("playing", now=18.0, app_active=True), "success")

    def test_bookmarks_aliases_youtube_and_backup_round_trip(self):
        state = hc_store.HouseControlState()
        cfg = state.configure_tv_rooms(
            {
                "household_favorites": [
                    {"id": "yt1", "name": "Fireplace", "kind": "youtube", "target": "https://youtu.be/dQw4w9WgXcQ"},
                    {"id": "ch7", "name": "Seven", "kind": "channel", "number": "7.1", "aliases": ["70", "7"]},
                    {"id": "nf", "name": "Netflix", "kind": "app", "target": "com.netflix.ninja"},
                ],
                "rooms": [
                    {
                        "room_id": "den",
                        "area_id": "living",
                        "name": "Den TV",
                        "streamer_type": "android_tv",
                        "tv_entity": "media_player.den_tv",
                        "volume_limit_pct": 60,
                        "favorites_mode": "inherit",
                    }
                ],
            },
            now_ms=1000,
        )
        self.assertEqual(cfg["household_favorites"][0]["target"], "dQw4w9WgXcQ")
        resolved = tv_rooms.resolve_room_favorites(cfg["rooms"][0], cfg["household_favorites"])
        self.assertEqual(tv_rooms.resolve_bookmark_by_query("70", resolved)["id"], "ch7")

        # Server sleep timer lifecycle & non-admin visibility
        state.arm_tv_sleep_timer("den", 45, actor="Alex", now_ms=2000)
        safe = hc_store.sanitize_state_for_user(state.data, is_admin=False)
        self.assertEqual(safe["tv_sleep_timers"]["den"]["fire_at_ms"], 2000 + 45 * 60_000)
        self.assertEqual(state.pop_due_tv_sleep_timers(now_ms=2000 + 44 * 60_000), [])
        self.assertEqual(state.pop_due_tv_sleep_timers(now_ms=2000 + 46 * 60_000), ["den"])

        # Portable backup includes tv_rooms and Repairs flags missing TV entities
        backup = state.export_backup(now_ms=5000)
        self.assertEqual(len(backup["tv_rooms"]["rooms"]), 1)
        issues = hc_repairs.find_repair_issues(state.data, entity_ids=set())
        self.assertTrue(any("Den TV" in i["summary"] and "media_player.den_tv" in i["summary"] for i in issues))

    def test_volume_clamp_and_key_translation(self):
        calls = []

        async def _fake_call(d, s, data):
            calls.append((d, s, data))

        mgr = tv_rooms.TvRoomManager(_fake_call, lambda _: {"state": "on"})
        room = {
            "room_id": "bed",
            "streamer_type": "apple_tv",
            "audio_entity": "media_player.bed_avr",
            "volume_limit_pct": 55,
        }
        clamped = asyncio.run(mgr.set_volume_capped(room, 92, debounce_ms=0))
        self.assertEqual(clamped, 55)
        self.assertEqual(calls[-1][2]["volume_level"], 0.55)
        self.assertEqual(tv_rooms.translate_tv_key("apple_tv", "select_hold"), ("select", 1200))
        self.assertEqual(tv_rooms.translate_tv_key("android_tv", "back"), ("BACK", 0))

    def test_bookmark_id_priority_nan_volume_and_manager_stop(self):
        items = [
            {"id": "news", "label": "Sports", "kind": "channel", "target": "50"},
            {"id": "sports", "label": "News", "kind": "channel", "target": "7"},
        ]
        self.assertEqual(tv_rooms.resolve_bookmark_by_query("sports", items)["target"], "7")
        for bad in (float("nan"), float("inf"), float("-inf")):
            with self.assertRaises(ValueError):
                tv_rooms.clamp_volume_pct(bad, 60)

        async def _fake_call(d, s, data):
            return None

        mgr = tv_rooms.TvRoomManager(_fake_call, lambda _: {"state": "on"})
        mgr.stop()
        # Repeated stop is safe and idempotent
        mgr.stop()


if __name__ == "__main__":
    unittest.main()
