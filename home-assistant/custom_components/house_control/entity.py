"""Base entity for Device-grouped Wall Panels in House Control."""

from __future__ import annotations

from typing import Any

from homeassistant.core import HomeAssistant, callback
from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.dispatcher import async_dispatcher_connect
from homeassistant.helpers.entity import Entity

from .const import DOMAIN, SIGNAL_PANEL_UPDATED


class HousePanelBaseEntity(Entity):
    """Shared DeviceInfo & dispatcher subscription for entities on a wall panel device."""

    _attr_has_entity_name = True
    _attr_should_poll = False

    def __init__(self, runtime: dict[str, Any], slug: str, key: str, label: str) -> None:
        self._runtime = runtime
        self._slug = slug
        self._key = key
        panel = self._panel()
        panel_name = str((panel or {}).get("name") or slug)
        self._attr_unique_id = f"{DOMAIN}_panel_{slug}_{key}"
        self._attr_name = label
        self._attr_device_info = DeviceInfo(
            identifiers={(DOMAIN, f"panel_{slug}")},
            name=panel_name,
            manufacturer="House Control",
            model="Wall Panel",
        )

    def _panel(self) -> dict[str, Any] | None:
        panels = (self._runtime["state"].data.get("wall_panels") or {})
        raw = panels.get(self._slug)
        return raw if isinstance(raw, dict) else None

    async def async_added_to_hass(self) -> None:
        self.async_on_remove(
            async_dispatcher_connect(self.hass, SIGNAL_PANEL_UPDATED, self._handle_update)
        )

    @callback
    def _handle_update(self) -> None:
        self.async_write_ha_state()


def register_dynamic_panel_entities(
    hass: HomeAssistant,
    runtime: dict[str, Any],
    async_add_entities: Any,
    descriptors: tuple[tuple[str, ...], ...],
    factory: Any,
) -> Any:
    """Spawn entities for currently known panels and discover new panels live."""
    known: set[tuple[str, str]] = set()

    @callback
    def _sync() -> None:
        panels = runtime["state"].data.get("wall_panels") or {}
        to_add = []
        for slug in panels:
            for desc in descriptors:
                key = desc[0]
                token = (slug, key)
                if token not in known:
                    known.add(token)
                    to_add.append(factory(runtime, slug, *desc))
        if to_add:
            async_add_entities(to_add)

    _sync()
    return async_dispatcher_connect(hass, SIGNAL_PANEL_UPDATED, _sync)
