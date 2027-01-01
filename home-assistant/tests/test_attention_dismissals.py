"""Unit tests for household-wide tab attention dismissal syncing."""

from __future__ import annotations

import asyncio
from pathlib import Path
import sys
import types
import unittest

ROOT = Path(__file__).resolve().parents[2]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from tools._ha_stubs import install_ha_stubs  # noqa: E402


class _FakeUser:
    def __init__(self, uid: str, name: str, is_admin: bool) -> None:
        self.id = uid
        self.name = name
        self.is_admin = is_admin


class _FakeConn:
    def __init__(self, user: _FakeUser) -> None:
        self.user = user
        self.subscriptions: dict = {}
        self.messages: list[dict] = []

    def send_result(self, msg_id: int, result=None) -> None:
        self.messages.append({"id": msg_id, "type": "result", "success": True, "result": result})

    def send_error(self, msg_id: int, code: str, message: str) -> None:
        self.messages.append({"id": msg_id, "type": "result", "success": False, "error": {"code": code, "message": message}})

    def send_message(self, payload: dict) -> None:
        self.messages.append(payload)


def _load_modules():
    import importlib

    hc_dir = ROOT / "home-assistant" / "custom_components" / "house_control"
    pkg_name = "custom_components.house_control"
    if "custom_components" not in sys.modules:
        pkg_root = types.ModuleType("custom_components")
        pkg_root.__path__ = [str(hc_dir.parent)]
        sys.modules["custom_components"] = pkg_root
    if pkg_name not in sys.modules:
        pkg = types.ModuleType(pkg_name)
        pkg.__path__ = [str(hc_dir)]
        sys.modules[pkg_name] = pkg
    const = importlib.import_module(f"{pkg_name}.const")
    store_mod = importlib.import_module(f"{pkg_name}.store")
    push_hub_mod = importlib.import_module(f"{pkg_name}.push_hub")
    ws_core = importlib.import_module(f"{pkg_name}.ws_core")
    ws_api = importlib.import_module(f"{pkg_name}.websocket_api")
    return const, store_mod, push_hub_mod, ws_core, ws_api


class AttentionDismissalsTests(unittest.TestCase):
    def test_dismiss_and_undismiss_sync_to_admin_and_non_admin_and_enforce_rbac(self) -> None:
        async def _run() -> None:
            with install_ha_stubs():
                const, store_mod, push_hub_mod, _ws_core, ws_api = _load_modules()
                state = store_mod.HouseControlState()
                state.data["shared_config"] = {
                    "user_access_policies": [
                        {"user_id": "u_blocked", "enabled": True, "expires_at_ms": 1_000},
                    ]
                }
                hub = push_hub_mod.HouseControlPushHub()
                notified: list[list[str]] = []

                async def fake_save() -> None:
                    return None

                def notify(sections):
                    secs = list(sections)
                    notified.append(secs)
                    hub.publish(state.data, secs)

                hass = types.SimpleNamespace(
                    data={
                        const.DOMAIN: {
                            "state": state,
                            "lock": asyncio.Lock(),
                            "save": fake_save,
                            "notify": notify,
                            "push_hub": hub,
                        }
                    }
                )
                admin = _FakeConn(_FakeUser("u_admin", "Admin", True))
                member = _FakeConn(_FakeUser("u_member", "Sam", False))
                blocked = _FakeConn(_FakeUser("u_blocked", "Revoked", False))

                ws_api.ws_subscribe(hass, admin, {"id": 1, "type": "house_control/subscribe"})
                ws_api.ws_subscribe(hass, member, {"id": 2, "type": "house_control/subscribe"})

                # Blocked/revoked user rejected
                await ws_api.ws_dismiss_attention(
                    hass,
                    blocked,
                    {"id": 3, "type": "house_control/dismiss_attention", "attention_id": "appliance_done:washer"},
                )
                self.assertFalse(blocked.messages[-1]["success"])
                self.assertEqual(blocked.messages[-1]["error"]["code"], "unauthorized")

                # Empty id rejected
                await ws_api.ws_dismiss_attention(
                    hass,
                    member,
                    {"id": 4, "type": "house_control/dismiss_attention", "attention_id": "   "},
                )
                self.assertFalse(member.messages[-1]["success"])
                self.assertEqual(member.messages[-1]["error"]["code"], "invalid_format")

                # Member dismissal persists and pushes delta to both admin and member
                await ws_api.ws_dismiss_attention(
                    hass,
                    member,
                    {
                        "id": 5,
                        "type": "house_control/dismiss_attention",
                        "attention_id": "appliance_done:washer",
                        "entity_changed_ms": 1_700_000_000_000,
                    },
                )
                self.assertTrue(member.messages[-1]["success"])
                entry = state.data["attention_dismissals"]["appliance_done:washer"]
                self.assertEqual(entry["dismissed_by"], "Sam")
                self.assertEqual(entry["entity_changed_ms"], 1_700_000_000_000)

                admin_events = [m["event"] for m in admin.messages if m.get("type") == "event"]
                member_events = [m["event"] for m in member.messages if m.get("type") == "event"]
                self.assertEqual(len(admin_events), 1)
                self.assertEqual(len(member_events), 1)
                self.assertIn("attention_dismissals", admin_events[-1]["changed"])
                self.assertIn("appliance_done:washer", member_events[-1]["attention_dismissals"])

                # Snapshot includes attention_dismissals for both roles
                self.assertIn(
                    "appliance_done:washer",
                    store_mod.sanitize_state_for_user(state.data, False)["attention_dismissals"],
                )
                self.assertIn(
                    "appliance_done:washer",
                    store_mod.sanitize_state_for_user(state.data, True)["attention_dismissals"],
                )

                # Undismiss removes entry and pushes updated empty dict
                await ws_api.ws_dismiss_attention(
                    hass,
                    admin,
                    {
                        "id": 6,
                        "type": "house_control/dismiss_attention",
                        "attention_id": "appliance_done:washer",
                        "undismiss": True,
                    },
                )
                self.assertTrue(admin.messages[-1]["success"])
                self.assertIsNone(admin.messages[-1]["result"]["dismissal"])
                self.assertEqual(state.data["attention_dismissals"], {})
                self.assertEqual(member.messages[-1]["event"]["attention_dismissals"], {})

        asyncio.run(_run())

    def test_retention_prunes_stale_entries_and_caps_at_128(self) -> None:
        with install_ha_stubs():
            _const, store_mod, _hub, ws_core, _ws_api = _load_modules()
            state = store_mod.HouseControlState()
            now = 2_000_000_000_000
            stale_ts = now - ws_core.ATTENTION_DISMISSAL_RETENTION_MS - 1_000
            state.data["attention_dismissals"] = {
                "stale:old": {"id": "stale:old", "dismissed_at_ms": stale_ts, "dismissed_by": "Old", "entity_changed_ms": 0}
            }
            for i in range(130):
                ws_core.mutate_attention_dismissal(state, f"item:{i}", "Tester", now_ms=now + i)
            dismissals = state.data["attention_dismissals"]
            self.assertNotIn("stale:old", dismissals)
            self.assertEqual(len(dismissals), ws_core.MAX_ATTENTION_DISMISSALS_COUNT)
            self.assertNotIn("item:0", dismissals)
            self.assertNotIn("item:1", dismissals)
            self.assertIn("item:129", dismissals)


if __name__ == "__main__":
    unittest.main()
