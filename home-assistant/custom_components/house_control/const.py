"""Constants for the House Control integration."""

DOMAIN = "house_control"
STORAGE_KEY = "house_control.state"
STORAGE_VERSION = 1

DEFAULT_MAX_THERMOSTAT_RUN_SEC = 3 * 3600
BRAIN_TICK_INTERVAL_SEC = 15
APPLIANCE_CLAIM_TTL_SEC = 4 * 3600

SIGNAL_PANEL_UPDATED = "house_control_panel_updated"
SIGNAL_PRESENCE_UPDATED = "house_control_presence_updated"
PLATFORMS = ("sensor", "binary_sensor", "switch")
