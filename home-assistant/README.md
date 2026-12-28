# Home Assistant Setup & Optional Packages

House Control works with any Home Assistant instance out of the box using Home Assistant's WebSocket and REST APIs.

## 1. Required: Create a Long-Lived Access Token

1. Open Home Assistant in a browser or the Companion app.
2. Tap your **Profile** (bottom-left) → **Security** tab.
3. Scroll to **Long-lived access tokens** → **Create token** (name it `House Control`).
4. Copy the token and paste it into the app's **Setup Wizard** along with your Home Assistant URL (e.g. `http://homeassistant.local:8123` or `http://192.168.x.x:8123`).

> **Tip:** If you also access Home Assistant remotely (e.g. via Nabu Casa, Cloudflare Tunnel, or reverse proxy), add your **Remote Home Assistant URL** in Setup. The app automatically uses your LAN URL at home and switches to the remote URL when away.

## 2. What Works Automatically (Zero Config)

As soon as you connect, the app auto-discovers:
- **Floors & Areas (Rooms)** from Home Assistant's Area & Floor registries
- **Lights, Climate (AC/Heat), Covers (Blinds), Media Players, Vacuums, Automations**
- **People** (`person.*`), **Calendars** (`calendar.*`), **Weather** (`weather.*`)
- **Security**: Locks (`lock.*`), Alarm (`alarm_control_panel.*`), Cameras (`camera.*`), Doorbell chimes (`event.*doorbell*` / `event.*chime*`)
- **Hidden entities**: Any entity marked **Hidden** in Home Assistant's entity registry is automatically hidden from the app UI.

## 3. Optional Always-On House Control Integration & Packages (No HACS Required)

House Control runs on-device by default, and **optionally** hands off One-Off Promises, Virtual Thermostat failsafes, Care/Baton atomic sync, **Lighting Schedule Studio** (`light_schedules.py`), **Energy Watch** (`energy_watch.py`), **Emergency Safeties & Kept Quiet** (`lena_safeties.py`), **Wall Panel Entities & 7-Day Lux Calibration** (`panel_state.py`), **Whole-Home BLE Occupancy Fusion & Carry Arbitration** (`presence.py`, `binary_sensor.py`, `sensor.py`), **Native HA Repairs Health Audits** (`repairs.py`), **Portable `house_control.backup.v1` Export/Restore**, and **Read-Only Grafana Sentinel Webhooks** (`sentinel.py` at `/api/house_control/sentinel/grafana`) to Home Assistant when `custom_components/house_control` is installed.

Run the single setup script against your local `/config` folder or over SSH (no HACS needed):

```bash
./home-assistant/install-ha.sh --target root@homeassistant.local:/config
```

Then in Home Assistant: **Settings → Devices & Services → + Add Integration → House Control**.
*(If you only want the YAML helpers manually, copy [`packages/house_console_helpers.yaml`](packages/house_console_helpers.yaml) into `config/packages/`.)*

## 4. Optional Integrations (Energy, EV, Pool, Appliances)

Specialized cards (Solar/Battery/Grid, EV, Pool, Coffee Machine, Washer/Dryer/Dishwasher, custom AQI) hide themselves cleanly until configured.

To enable any of them, open **Settings → Connection & Home → Entity Config JSON** inside the app and fill in the entity IDs you have under `"entities"`. Example:

```json
{
  "entities": {
    "pvPower": "sensor.solar_pv_power",
    "loadPower": "sensor.house_load_power",
    "batteryPower": "sensor.battery_power",
    "batterySoc": "sensor.battery_soc",
    "gridImportPower": "sensor.grid_import_power",
    "gridExportPower": "sensor.grid_export_power",
    "evName": "My EV",
    "evPrefix": "my_ev_",
    "evBatteryLevel": "sensor.my_ev_battery_level",
    "evRange": "sensor.my_ev_range",
    "dryerRunning": "input_boolean.clothes_dryer_running",
    "dryerPower": "sensor.dryer_plug_power",
    "broadcastScript": "script.broadcast_message"
  }
}
```

## 5. Auto-Syncing Config Across Household Devices

To share your home name and Entity Config JSON automatically across every tablet and phone in your household — even when family members sign in with their own Home Assistant accounts:

1. No YAML or template sensor is required: household configuration auto-syncs through Home Assistant's admin-only Lovelace storage (`house-console-config`) and the optional `house_control` integration installed by [`install-ha.sh`](install-ha.sh).
2. On your primary admin device, open **Settings → Household Config Sync → Push to HA** (or **Save**).
3. Every other device signed into that Home Assistant instance automatically pulls the non-secret shared config on sign-in and receives live updates on change; personal tokens, PINs, and guest Wi-Fi passwords never sync through HA.

> **Privacy note:** Personal credentials (HA URLs, tokens, OAuth sessions) and per-device settings (theme, wall/kiosk mode, room positioning) are **never** synced — only the shared home config.

## 6. Lock-Screen Doorbell Calls (Zero-Battery Push via UnifiedPush / `ntfy`)

To wake a locked phone straight into the live doorbell video call screen with **zero idle battery drain** and **no Firebase keys**:

1. Install **`ntfy`** (or any UnifiedPush distributor) on your phone — self-hosted or `ntfy.sh`.
2. In the app, open **Settings → Doorbell & Video Intercom → Zero-Battery Push (UnifiedPush / ntfy)** and tap **Connect ntfy**.
3. Tap **Copy HA Push YAML** and paste the generated `rest_command` and `automation` into Home Assistant (it includes your unique push endpoint URL and device-local shared secret, validated in constant time on the phone).
4. On Android 14+, tap **Allow full-screen notifications** if prompted so the call screen opens directly over your lock screen.

*(If you'd rather not install a distributor app, toggle **Show over lock screen (background)** in the same card to use the built-in local foreground listener instead.)*
