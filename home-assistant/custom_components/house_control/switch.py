"""Per-panel setting switch entities (Photos at night, Knock at night, Re-sync on HA restart)."""

from __future__ import annotations

from typing import Any

from homeassistant.components.switch import SwitchEntity
from homeassistant.config_entries import ConfigEntry
from homeassistant.const import EntityCategory
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddEntitiesCallback

from .const import DOMAIN
from .entity import HousePanelBaseEntity, register_dynamic_panel_entities

SWITCH_DESCRIPTORS = (
    ("photos_at_night", "Photos at night"),
    ("knock_at_night", "Knock at night"),
    ("reload_after_restart", "Re-sync after HA restart"),
)


class HousePanelOptionSwitch(HousePanelBaseEntity, SwitchEntity):
    """Config switch synced bidirectionally between Home Assistant and the panel app."""

    _attr_entity_category = EntityCategory.CONFIG

    def __init__(self, runtime: dict[str, Any], slug: str, key: str, label: str) -> None:
        super().__init__(runtime, slug, key, label)

    @property
    def is_on(self) -> bool | None:
        panel = self._panel()
        if panel is None:
            return None
        return bool(panel.get(self._key))

    async def _set_value(self, value: bool) -> None:
        async with self._runtime["lock"]:
            self._runtime["state"].set_panel_option(self._slug, self._key, value)
            await self._runtime["save"]()
        self._runtime["notify"](["wall_panels"])

    async def async_turn_on(self, **kwargs: Any) -> None:
        await self._set_value(True)

    async def async_turn_off(self, **kwargs: Any) -> None:
        await self._set_value(False)


async def async_setup_entry(
    hass: HomeAssistant,
    entry: ConfigEntry,
    async_add_entities: AddEntitiesCallback,
) -> None:
    """Set up dynamic device-grouped wall panel switches."""
    runtime = hass.data[DOMAIN]
    unsub = register_dynamic_panel_entities(hass, runtime, async_add_entities, SWITCH_DESCRIPTORS, HousePanelOptionSwitch)
    entry.async_on_unload(unsub)
