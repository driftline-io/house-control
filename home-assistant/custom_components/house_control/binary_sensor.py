"""Per-panel binary sensor entities (Dark, Motion, Face Presence, Screen) grouped by panel device."""

from __future__ import annotations

from typing import Any

from homeassistant.components.binary_sensor import (
    BinarySensorDeviceClass,
    BinarySensorEntity,
)
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant, callback
from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.dispatcher import async_dispatcher_connect
from homeassistant.helpers.entity_platform import AddEntitiesCallback

from .const import DOMAIN, SIGNAL_PRESENCE_UPDATED
from .entity import HousePanelBaseEntity, register_dynamic_panel_entities
from .panel_state import sanitize_panel_slug

BINARY_DESCRIPTORS = (
    ("dark", "Dark", None),
    ("motion", "Motion", BinarySensorDeviceClass.MOTION),
    ("face", "Face presence", BinarySensorDeviceClass.OCCUPANCY),
    ("screen", "Screen", BinarySensorDeviceClass.RUNNING),
)


class HousePanelBinarySensor(HousePanelBaseEntity, BinarySensorEntity):
    """Darkness and presence binary sensor attached to a wall panel HA Device."""

    def __init__(
        self,
        runtime: dict[str, Any],
        slug: str,
        key: str,
        label: str,
        device_class: BinarySensorDeviceClass | None,
    ) -> None:
        super().__init__(runtime, slug, key, label)
        self._attr_device_class = device_class

    @property
    def is_on(self) -> bool | None:
        panel = self._panel()
        if panel is None or panel.get(self._key) is None:
            return None
        return bool(panel.get(self._key))

    @property
    def extra_state_attributes(self) -> dict[str, Any] | None:
        if self._key != "dark":
            return None
        panel = self._panel()
        if panel is None or panel.get("lux") is None:
            return None
        return {"lux": panel.get("lux")}


async def async_setup_entry(
    hass: HomeAssistant,
    entry: ConfigEntry,
    async_add_entities: AddEntitiesCallback,
) -> None:
    """Set up dynamic device-grouped wall panel binary sensors."""
    runtime = hass.data[DOMAIN]
    unsub_panels = register_dynamic_panel_entities(hass, runtime, async_add_entities, BINARY_DESCRIPTORS, HousePanelBinarySensor)
    entry.async_on_unload(unsub_panels)

    known_areas: set[str] = set()

    @callback
    def _sync_areas() -> None:
        areas = ((runtime["state"].data.get("presence_state") or {}).get("areas") or {})
        to_add = []
        for area_id in areas:
            if area_id not in known_areas:
                known_areas.add(area_id)
                to_add.append(HouseAreaOccupancyBinarySensor(runtime, area_id))
        if to_add:
            async_add_entities(to_add)

    _sync_areas()
    entry.async_on_unload(async_dispatcher_connect(hass, SIGNAL_PRESENCE_UPDATED, _sync_areas))


class HouseAreaOccupancyBinarySensor(BinarySensorEntity):
    """Fused BLE + motion/presence/door area occupancy sensor exposed by House Control."""

    _attr_has_entity_name = True
    _attr_should_poll = False
    _attr_device_class = BinarySensorDeviceClass.OCCUPANCY

    def __init__(self, runtime: dict[str, Any], area_id: str) -> None:
        self._runtime = runtime
        self._area_id = area_id
        slug = sanitize_panel_slug(area_id)
        area = self._area() or {}
        name = str(area.get("area_name") or area_id)
        self._attr_unique_id = f"{DOMAIN}_area_{slug}_occupancy"
        self._attr_name = f"{name} occupancy"
        self._attr_device_info = DeviceInfo(
            identifiers={(DOMAIN, "presence_fusion")},
            name="House Control Presence",
            manufacturer="House Control",
            model="Area Occupancy Fusion",
        )

    def _area(self) -> dict[str, Any] | None:
        areas = ((self._runtime["state"].data.get("presence_state") or {}).get("areas") or {})
        val = areas.get(self._area_id)
        return val if isinstance(val, dict) else None

    async def async_added_to_hass(self) -> None:
        if self.entity_id:
            self._runtime.setdefault("own_entity_ids", set()).add(self.entity_id)
        self.async_on_remove(async_dispatcher_connect(self.hass, SIGNAL_PRESENCE_UPDATED, self._handle_update))

    @callback
    def _handle_update(self) -> None:
        self.async_write_ha_state()

    @property
    def is_on(self) -> bool | None:
        area = self._area()
        return None if area is None else bool(area.get("occupied"))

    @property
    def extra_state_attributes(self) -> dict[str, Any] | None:
        area = self._area()
        if area is None:
            return None
        return {
            "area_id": self._area_id,
            "mode": area.get("mode", "weighted"),
            "confidence_pct": area.get("confidence_pct", 0),
            "ble_score": area.get("ble_score", 0.0),
            "sensor_score": area.get("sensor_score", 0.0),
            "occupants": list(area.get("occupants") or []),
            "spot_count": area.get("spot_count", 0),
        }
