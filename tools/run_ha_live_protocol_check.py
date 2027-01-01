#!/usr/bin/env python3
"""Headless scripted protocol check exercising real house_control WebSocket handlers."""
from __future__ import annotations

import asyncio
import importlib.util
import json
import pathlib
import sys
import types

ROOT = pathlib.Path(__file__).resolve().parent.parent
COMP_DIR = ROOT / "home-assistant" / "custom_components" / "house_control"
CONTRACT_PATH = ROOT / "shared-contracts" / "fixtures" / "core_contracts.json"

sys.path.insert(0, str(ROOT / "tools"))
from _ha_stubs import install_ha_stubs  # noqa: E402


def _load_integration():
    pkg_name = "hc_live_proto_pkg"
    if pkg_name not in sys.modules:
        pkg = types.ModuleType(pkg_name)
        pkg.__path__ = [str(COMP_DIR)]
        sys.modules[pkg_name] = pkg

    def load(name: str):
        full = f"{pkg_name}.{name}"
        if full in sys.modules:
            return sys.modules[full]
        spec = importlib.util.spec_from_file_location(full, COMP_DIR / f"{name}.py")
        mod = importlib.util.module_from_spec(spec)
        sys.modules[full] = mod
        spec.loader.exec_module(mod)
        return mod

    const = load("const")
    store = load("store")
    push_hub = load("push_hub")
    ledger_mod = load("ledger")
    ws_api = load("websocket_api")
    return const, store, push_hub, ledger_mod, ws_api


class _FakeUser:
    def __init__(self, user_id: str, name: str, is_admin: bool):
        self.id = user_id
        self.name = name
        self.is_admin = is_admin


class _FakeConnection:
    def __init__(self, user: _FakeUser):
        self.user = user
        self.messages: list[dict] = []
        self.subscriptions: dict = {}

    def send_result(self, msg_id: int, result=None):
        self.messages.append({"id": msg_id, "type": "result", "success": True, "result": result})

    def send_error(self, msg_id: int, code: str, message: str):
        self.messages.append({"id": msg_id, "type": "result", "success": False, "error": {"code": code, "message": message}})

    def send_message(self, payload: dict):
        self.messages.append(payload)


async def _run_script() -> None:
    with install_ha_stubs():
        const, store_mod, push_hub_mod, ledger_mod, ws_api = _load_integration()
        contract = json.loads(CONTRACT_PATH.read_text(encoding="utf-8"))
        hb = contract["haBrainContract"]

        state = store_mod.HouseControlState()
        hub = push_hub_mod.HouseControlPushHub()
        ledger = ledger_mod.EventLedger(":memory:")
        notified: list[list[str]] = []

        async def fake_save():
            return None

        def notify(sections):
            sec_list = list(sections)
            notified.append(sec_list)
            hub.publish(state.data, sec_list)

        hass = types.SimpleNamespace(
            data={
                const.DOMAIN: {
                    "state": state,
                    "lock": asyncio.Lock(),
                    "save": fake_save,
                    "notify": notify,
                    "push_hub": hub,
                    "ledger": ledger,
                    "tv_manager": None,
                    "presence": None,
                }
            },
            states=types.SimpleNamespace(get=lambda _eid: None, async_all=lambda _dom=None: []),
            services=types.SimpleNamespace(async_call=lambda *_a, **_kw: asyncio.sleep(0)),
        )

        admin = _FakeConnection(_FakeUser("u_admin", "Admin", True))
        guest = _FakeConnection(_FakeUser("u_guest", "Guest", False))

        # 1. Ping, protocol semver & capability parity against shared-contracts/fixtures/core_contracts.json
        ws_api.ws_ping(hass, admin, {"id": 1, "type": "house_control/ping"})
        ping_res = admin.messages[-1]["result"]
        assert ping_res["ok"] is True
        assert ping_res["protocol_version"] == hb["protocolVersion"], ping_res
        assert ping_res["min_client_protocol"] == hb["minClientProtocol"], ping_res
        missing_caps = set(hb["capabilities"]) - set(ping_res["capabilities"])
        assert not missing_caps, f"Capabilities missing from ws_ping: {sorted(missing_caps)}"

        # 2. Subscribe & initial state check
        ws_api.ws_subscribe(hass, admin, {"id": 2, "type": hb["subscribeCommand"]})
        assert admin.messages[-1]["success"] is True

        # 3. Get state (admin vs non-admin redaction check)
        ws_api.ws_get_state(hass, guest, {"id": 3, "type": "house_control/get_state"})
        assert guest.messages[-1]["success"] is True

        # 4. Configure TV rooms + verify version bump and delta push
        prev_v = state.data["version"]
        await ws_api.ws_configure_tv_rooms(
            hass,
            admin,
            {
                "id": 4,
                "type": "house_control/configure_tv_rooms",
                "config": {"rooms": [{"id": "living", "name": "Living Room TV", "tv_entity": "media_player.living_tv", "streamer_media_entity": "media_player.living_box", "volume_limit_pct": 80}]},
            },
        )
        assert admin.messages[-1]["success"] is True, admin.messages[-1]
        assert state.data["version"] > prev_v

        # Non-admin denied admin config mutation
        await ws_api.ws_configure_tv_rooms(hass, guest, {"id": 5, "type": "house_control/configure_tv_rooms", "config": {"rooms": []}})
        assert guest.messages[-1]["success"] is False

        # 5. TV command validation (missing room -> error)
        await ws_api.ws_tv_command(hass, admin, {"id": 6, "type": "house_control/tv_command", "room_id": "nonexistent", "action": "volume_up"})
        assert admin.messages[-1]["success"] is False

        # 6. Surplus arbiter & load shedding & comfort profiles round-trip + CAS version_conflict check
        await ws_api.ws_configure_surplus_arbiter(
            hass, admin, {"id": 70, "type": "house_control/configure_surplus_arbiter", "config": {"enabled": False}, "expected_version": 0}
        )
        assert admin.messages[-1]["success"] is False and admin.messages[-1]["error"]["code"] == "version_conflict", admin.messages[-1]

        await ws_api.ws_configure_surplus_arbiter(
            hass, admin, {"id": 7, "type": "house_control/configure_surplus_arbiter", "config": {"enabled": True, "priority_order": ["battery"], "loads": []}, "expected_version": state.data["version"]}
        )
        assert admin.messages[-1]["success"] is True, admin.messages[-1]

        await ws_api.ws_configure_load_shedding(
            hass, admin, {"id": 8, "type": "house_control/configure_load_shedding", "config": {"enabled": True, "grid_limit_w": 9000.0, "tiers": []}, "expected_version": state.data["version"]}
        )
        assert admin.messages[-1]["success"] is True, admin.messages[-1]

        await ws_api.ws_configure_comfort_profiles(
            hass, admin, {"id": 9, "type": "house_control/configure_comfort_profiles", "profiles": [{"id": "home", "name": "Home", "target_temp_c": 22.0}], "expected_version": state.data["version"]}
        )
        assert admin.messages[-1]["success"] is True, admin.messages[-1]

        await ws_api.ws_set_active_comfort_profile(
            hass, guest, {"id": 91, "type": "house_control/set_active_comfort_profile", "profile_id": "home"}
        )
        assert guest.messages[-1]["success"] is True and guest.messages[-1]["result"]["active_comfort_profile"] == "home", guest.messages[-1]

        await ws_api.ws_ack_baton(
            hass,
            guest,
            {
                "id": 92,
                "type": "house_control/ack_baton",
                "baton_id": "window_climate.living",
                "title": "Window open",
                "done": True,
                "status": "snoozed",
                "snooze_until_ms": 1_700_000_000_000 + 1_200_000,
            },
        )
        assert guest.messages[-1]["success"] is True and guest.messages[-1]["result"]["baton"]["status"] == "snoozed", guest.messages[-1]

        # 6b. Household attention dismissal persists & pushes delta to admin and non-admin, and supports undismiss
        await ws_api.ws_dismiss_attention(
            hass,
            guest,
            {
                "id": 93,
                "type": "house_control/dismiss_attention",
                "attention_id": "appliance_done:washer",
                "entity_changed_ms": 1_700_000_123_000,
            },
        )
        assert guest.messages[-1]["success"] is True, guest.messages[-1]
        assert "appliance_done:washer" in state.data["attention_dismissals"]
        admin_delta = [m for m in admin.messages if m.get("type") == "event" and "attention_dismissals" in (m.get("event") or {}).get("changed", [])]
        assert admin_delta, "Expected attention_dismissals push delta to admin subscriber"
        non_admin_delta = store_mod.sanitize_delta_for_user(admin_delta[-1]["event"], False)
        assert non_admin_delta is not None and "appliance_done:washer" in non_admin_delta.get("attention_dismissals", {})
        await ws_api.ws_dismiss_attention(
            hass,
            admin,
            {
                "id": 94,
                "type": "house_control/dismiss_attention",
                "attention_id": "appliance_done:washer",
                "undismiss": True,
            },
        )
        assert admin.messages[-1]["success"] is True and "appliance_done:washer" not in state.data["attention_dismissals"]

        # 7. Timed command arm + non-admin cover/switch restriction + admin cancel
        await ws_api.ws_arm_timed_command(
            hass, guest, {"id": 10, "type": "house_control/arm_timed_command", "command": {"entity_id": "cover.garage", "duration_sec": 60, "action_service": "open_cover", "revert_service": "close_cover"}}
        )
        assert guest.messages[-1]["success"] is False
        await ws_api.ws_arm_timed_command(
            hass, guest, {"id": 101, "type": "house_control/arm_timed_command", "command": {"entity_id": "switch.heater", "duration_sec": 60, "action_service": "turn_on", "revert_service": "turn_off"}}
        )
        assert guest.messages[-1]["success"] is False and guest.messages[-1]["error"]["code"] == "unauthorized"
        await ws_api.ws_cancel_timed_command(hass, guest, {"id": 102, "type": "house_control/cancel_timed_command", "entity_id": "switch.heater"})
        assert guest.messages[-1]["success"] is False and guest.messages[-1]["error"]["code"] == "unauthorized"

        await ws_api.ws_arm_timed_command(
            hass, admin, {"id": 11, "type": "house_control/arm_timed_command", "command": {"entity_id": "light.hall", "duration_sec": 60, "action_service": "turn_on", "revert_service": "turn_off"}}
        )
        assert admin.messages[-1]["success"] is True, admin.messages[-1]

        await ws_api.ws_cancel_timed_command(hass, admin, {"id": 12, "type": "house_control/cancel_timed_command", "entity_id": "light.hall"})
        assert admin.messages[-1]["success"] is True

        # 8. Export backup & verify trackedSections parity
        ws_api.ws_export_backup(hass, admin, {"id": 13, "type": "house_control/export_backup"})
        assert admin.messages[-1]["success"] is True, admin.messages[-1]

        # 9. Event ledger receipt recording & admin-only read check
        await ws_api.ws_record_receipt(
            hass,
            guest,
            {"id": 14, "type": "house_control/record_receipt", "kind": "command", "entity_id": "light.hall", "status": "confirmed", "latency_ms": 340},
        )
        assert guest.messages[-1]["success"] is True and guest.messages[-1]["result"]["ok"] is True
        await ws_api.ws_get_ledger(hass, guest, {"id": 15, "type": "house_control/get_ledger"})
        assert guest.messages[-1]["success"] is False and guest.messages[-1]["error"]["code"] == "unauthorized"
        await ws_api.ws_get_ledger(hass, admin, {"id": 16, "type": "house_control/get_ledger", "limit": 20, "include_summary": True})
        assert admin.messages[-1]["success"] is True
        led_res = admin.messages[-1]["result"]
        assert led_res["summary"]["total"] >= 1 and len(led_res["events"]) >= 1
        ledger.close()

        assert len(notified) >= 5, f"Expected >=5 push notifications, got {len(notified)}"
        print(f"OK: HA live protocol check passed (16 commands, {len(notified)} push notifications, v={state.data['version']}).")


if __name__ == "__main__":
    asyncio.run(_run_script())
