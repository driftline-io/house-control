"""Config flow for House Control (zero-YAML, single-instance setup)."""

from __future__ import annotations

from typing import Any

from homeassistant import config_entries

from .const import DOMAIN


class HouseControlConfigFlow(config_entries.ConfigFlow, domain=DOMAIN):
    """Handle a config flow for House Control."""

    VERSION = 1

    async def async_step_user(
        self, user_input: dict[str, Any] | None = None
    ) -> config_entries.FlowResult:
        if self._async_current_entries():
            return self.async_abort(reason="single_instance_allowed")
        if user_input is not None:
            return self.async_create_entry(title="House Control", data={})
        return self.async_show_form(step_id="user")
