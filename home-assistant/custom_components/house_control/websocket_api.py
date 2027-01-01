"""WebSocket API facade for House Control dual-mode sync and always-on brain."""

from __future__ import annotations

from typing import Any

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant, callback

from .const import DOMAIN, MIN_CLIENT_PROTOCOL, PROTOCOL_VERSION
from .store import sanitize_state_for_user
from .ws_alerts_pairing import (  # noqa: F401
    AlertCallSnapshotView,
    DevicePairingExchangeView,
    ws_alert_answer,
    ws_alert_cancel,
    ws_alert_decline,
    ws_alert_hangup,
    ws_alert_list,
    ws_alert_report_timing,
    ws_alert_run_action,
    ws_alert_set_diagnostics,
    ws_alert_start,
    ws_pairing_create,
    ws_pairing_list_devices,
    ws_pairing_register_device,
    ws_pairing_renew_token,
    ws_pairing_revoke_device,
    ws_time,
)
from .ws_common import (  # noqa: F401
    HomeAssistantView,
    _actor_name,
    _check_expected_version,
    _display_name_for_conn,
    _get_runtime,
    _is_admin,
    _refresh_token_id_for_conn,
    _resolve_bound_device_id,
    _resolve_entity_area_id,
    _user_id,
)
from .ws_core import (  # noqa: F401
    SentinelGrafanaWebhookView,
    process_sentinel_grafana_post,
    ws_ack_baton,
    ws_ack_sentinel_incident,
    ws_add_promise,
    ws_audit_repairs,
    ws_calibrate_panel_lux,
    ws_claim_appliance,
    ws_clear_rescue,
    ws_configure_sentinel,
    ws_delete_promise,
    ws_dismiss_attention,
    ws_export_backup,
    ws_override_light_schedule,
    ws_record_kept_quiet,
    ws_rehearse_emergency,
    ws_report_panel_state,
    ws_restore_backup,
    ws_set_automation_respect,
    ws_set_energy_watch,
    ws_set_panel_option,
    ws_skip_light_schedule,
    ws_sync_light_schedules,
    ws_sync_promises,
    ws_sync_thermostats,
    ws_trigger_light_schedule,
    ws_update_config,
)
from .ws_energy_memory import (  # noqa: F401
    ws_arm_timed_command,
    ws_cancel_timed_command,
    ws_configure_comfort_profiles,
    ws_configure_load_shedding,
    ws_configure_surplus_arbiter,
    ws_explain_entity,
    ws_get_ledger,
    ws_record_pv_day,
    ws_record_receipt,
    ws_reset_pv_baseline,
    ws_run_energy_mpc,
    ws_search_memory,
    ws_set_active_comfort_profile,
    ws_while_you_were_out,
)
from .ws_magic_pass import (  # noqa: F401
    MagicPassActionView,
    MagicPassCookieActionView,
    MagicPassPortalSessionView,
    MagicPassPortalView,
    process_magic_pass_action,
    ws_issue_magic_pass,
    ws_list_magic_passes,
    ws_revoke_magic_pass,
)
from .ws_dossier_floorplan import (  # noqa: F401
    ws_get_floorplan_meta,
    ws_get_home_dossier,
    ws_save_floorplan_meta,
    ws_save_home_dossier,
)
from .ws_presence_tv import (  # noqa: F401
    ws_configure_presence,
    ws_configure_tv_rooms,
    ws_ingest_ble_sightings,
    ws_record_presence_spot,
    ws_tv_command,
)


def async_register_websocket(hass: HomeAssistant) -> None:
    """Register House Control WebSocket commands."""
    for handler in (
        ws_ping,
        ws_get_state,
        ws_subscribe,
        ws_update_config,
        ws_ack_baton,
        ws_dismiss_attention,
        ws_claim_appliance,
        ws_add_promise,
        ws_delete_promise,
        ws_sync_promises,
        ws_sync_thermostats,
        ws_sync_light_schedules,
        ws_skip_light_schedule,
        ws_override_light_schedule,
        ws_trigger_light_schedule,
        ws_clear_rescue,
        ws_set_energy_watch,
        ws_record_kept_quiet,
        ws_set_automation_respect,
        ws_rehearse_emergency,
        ws_report_panel_state,
        ws_set_panel_option,
        ws_ack_sentinel_incident,
        ws_configure_sentinel,
        ws_calibrate_panel_lux,
        ws_export_backup,
        ws_restore_backup,
        ws_audit_repairs,
        ws_configure_presence,
        ws_record_presence_spot,
        ws_ingest_ble_sightings,
        ws_configure_tv_rooms,
        ws_tv_command,
        ws_configure_surplus_arbiter,
        ws_record_pv_day,
        ws_reset_pv_baseline,
        ws_arm_timed_command,
        ws_cancel_timed_command,
        ws_configure_load_shedding,
        ws_configure_comfort_profiles,
        ws_set_active_comfort_profile,
        ws_get_ledger,
        ws_record_receipt,
        ws_issue_magic_pass,
        ws_revoke_magic_pass,
        ws_list_magic_passes,
        ws_explain_entity,
        ws_search_memory,
        ws_while_you_were_out,
        ws_run_energy_mpc,
        ws_alert_start,
        ws_alert_answer,
        ws_alert_decline,
        ws_alert_hangup,
        ws_alert_cancel,
        ws_alert_run_action,
        ws_alert_list,
        ws_alert_set_diagnostics,
        ws_time,
        ws_alert_report_timing,
        ws_pairing_create,
        ws_pairing_register_device,
        ws_pairing_renew_token,
        ws_pairing_list_devices,
        ws_pairing_revoke_device,
        ws_get_home_dossier,
        ws_save_home_dossier,
        ws_get_floorplan_meta,
        ws_save_floorplan_meta,
    ):
        websocket_api.async_register_command(hass, handler)


@websocket_api.websocket_command({vol.Required("type"): "house_control/ping"})
@callback
def ws_ping(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = hass.data.get(DOMAIN)
    version = runtime["state"].data.get("version", 0) if runtime else 0
    connection.send_result(
        msg["id"],
        {
            "ok": True,
            "version": version,
            "protocol_version": PROTOCOL_VERSION,
            "min_client_protocol": MIN_CLIENT_PROTOCOL,
            "capabilities": [
                "promises",
                "thermostats",
                "batons",
                "claims",
                "subscribe",
                "light_schedules",
                "energy_watch",
                "emergency_safeties",
                "kept_quiet",
                "wall_panels",
                "sentinel",
                "portable_backup",
                "presence_fusion",
                "repairs_audit",
                "lux_calibration",
                "tv_rooms",
                "tv_sleep_timers",
                "mood_sync",
                "surplus_arbiter",
                "pv_health",
                "timed_commands",
                "load_shedding",
                "comfort_profiles",
                "event_ledger",
                "alert_calls",
                "qr_device_pairing",
                "alert_latency_trace",
                "home_dossier",
                "floorplan_meta",
                "attention_dismissals",
            ],
        },
    )


@websocket_api.websocket_command({vol.Required("type"): "house_control/get_state"})
@callback
def ws_get_state(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    connection.send_result(msg["id"], sanitize_state_for_user(runtime["state"].data, _is_admin(connection)))


@websocket_api.websocket_command({vol.Required("type"): "house_control/subscribe"})
@callback
def ws_subscribe(
    hass: HomeAssistant,
    connection: websocket_api.ActiveConnection,
    msg: dict[str, Any],
) -> None:
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    sub_id = msg["id"]
    hub = runtime["push_hub"]
    is_admin = _is_admin(connection)
    connection.subscriptions[sub_id] = hub.subscribe(
        (id(connection), sub_id),
        lambda delta: connection.send_message(websocket_api.event_message(sub_id, delta)),
        is_admin=is_admin,
    )
    data = sanitize_state_for_user(runtime["state"].data, is_admin)
    connection.send_result(sub_id, {"version": data.get("version", 0), "state": data})
