"""Per-panel sensor entities (Mode, Lux, Battery, Battery Temperature) grouped by panel device."""

from __future__ import annotations

from typing import Any

from homeassistant.components.sensor import (
    SensorDeviceClass,
    SensorEntity,
    SensorStateClass,
)
from homeassistant.config_entries import ConfigEntry
from homeassistant.const import LIGHT_LUX, PERCENTAGE, UnitOfTemperature
from homeassistant.core import HomeAssistant, callback
from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.dispatcher import async_dispatcher_connect
from homeassistant.helpers.entity_platform import AddEntitiesCallback

from .const import DOMAIN, SIGNAL_PRESENCE_UPDATED
from .entity import HousePanelBaseEntity, register_dynamic_panel_entities
from .panel_state import PANEL_MODES, sanitize_panel_slug

SENSOR_DESCRIPTORS = (
    ("mode", "Mode", SensorDeviceClass.ENUM, None, None),
    ("lux", "Light level", SensorDeviceClass.ILLUMINANCE, LIGHT_LUX, SensorStateClass.MEASUREMENT),
    ("battery_pct", "Battery", SensorDeviceClass.BATTERY, PERCENTAGE, SensorStateClass.MEASUREMENT),
    ("battery_temp_c", "Battery temperature", SensorDeviceClass.TEMPERATURE, UnitOfTemperature.CELSIUS, SensorStateClass.MEASUREMENT),
)


class HousePanelSensor(HousePanelBaseEntity, SensorEntity):
    """Numeric/enum telemetry sensor attached to a wall panel HA Device."""

    def __init__(
        self,
        runtime: dict[str, Any],
        slug: str,
        key: str,
        label: str,
        device_class: SensorDeviceClass | None,
        unit: str | None,
        state_class: SensorStateClass | None,
    ) -> None:
        super().__init__(runtime, slug, key, label)
        self._attr_device_class = device_class
        self._attr_native_unit_of_measurement = unit
        self._attr_state_class = state_class
        if key == "mode":
            self._attr_options = list(PANEL_MODES)

    @property
    def native_value(self) -> Any:
        panel = self._panel()
        return None if panel is None else panel.get(self._key)


async def async_setup_entry(
    hass: HomeAssistant,
    entry: ConfigEntry,
    async_add_entities: AddEntitiesCallback,
) -> None:
    """Set up dynamic device-grouped wall panel sensors."""
    runtime = hass.data[DOMAIN]
    unsub_panels = register_dynamic_panel_entities(hass, runtime, async_add_entities, SENSOR_DESCRIPTORS, HousePanelSensor)
    entry.async_on_unload(unsub_panels)

    known_people: set[str] = set()

    @callback
    def _sync_people() -> None:
        people = ((runtime["state"].data.get("presence_state") or {}).get("people") or {})
        to_add = []
        for pid in people:
            if pid not in known_people:
                known_people.add(pid)
                to_add.append(HousePersonAreaSensor(runtime, pid))
        if to_add:
            async_add_entities(to_add)

    _sync_people()
    entry.async_on_unload(async_dispatcher_connect(hass, SIGNAL_PRESENCE_UPDATED, _sync_people))


class HousePersonAreaSensor(SensorEntity):
    """Per-person carried-device arbitrated indoor room sensor."""

    _attr_has_entity_name = True
    _attr_should_poll = False

    def __init__(self, runtime: dict[str, Any], person_id: str) -> None:
        self._runtime = runtime
        self._person_id = person_id
        slug = sanitize_panel_slug(person_id.removeprefix("person."))
        person = self._person() or {}
        name = str(person.get("person_name") or person_id)
        self._attr_unique_id = f"{DOMAIN}_person_{slug}_area"
        self._attr_name = f"{name} room"
        self._attr_device_info = DeviceInfo(
            identifiers={(DOMAIN, "presence_fusion")},
            name="House Control Presence",
            manufacturer="House Control",
            model="Area Occupancy Fusion",
        )

    def _person(self) -> dict[str, Any] | None:
        people = ((self._runtime["state"].data.get("presence_state") or {}).get("people") or {})
        val = people.get(self._person_id)
        return val if isinstance(val, dict) else None

    async def async_added_to_hass(self) -> None:
        self.async_on_remove(async_dispatcher_connect(self.hass, SIGNAL_PRESENCE_UPDATED, self._handle_update))

    @callback
    def _handle_update(self) -> None:
        self.async_write_ha_state()

    @property
    def native_value(self) -> Any:
        person = self._person()
        return None if person is None else (person.get("area_name") or person.get("area_id"))

    @property
    def extra_state_attributes(self) -> dict[str, Any] | None:
        person = self._person()
        if person is None:
            return None
        return {
            "person_id": self._person_id,
            "area_id": person.get("area_id"),
            "carry_kind": person.get("carry_kind"),
            "carry_priority": person.get("carry_priority"),
            "confidence_pct": person.get("confidence_pct", 0),
        }
