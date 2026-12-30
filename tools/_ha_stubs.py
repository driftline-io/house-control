#!/usr/bin/env python3
"""Shared minimal Home Assistant & voluptuous stubs for headless CI/protocol checks."""
from __future__ import annotations

from contextlib import contextmanager
import datetime as _dt
import sys
import types
from typing import Iterator


@contextmanager
def install_ha_stubs() -> Iterator[None]:
    """Temporarily install minimal stdlib stubs covering HA imports used by house_control."""
    modules: dict[str, types.ModuleType] = {}

    ha_mod = types.ModuleType("homeassistant")
    ha_comp = types.ModuleType("homeassistant.components")
    ha_ws = types.ModuleType("homeassistant.components.websocket_api")
    ha_ws.websocket_command = lambda _schema: (lambda fn: fn)
    ha_ws.require_admin = lambda fn: fn
    ha_ws.async_response = lambda fn: fn
    ha_ws.async_register_command = lambda *_a, **_kw: None
    ha_ws.event_message = lambda sid, payload: {"id": sid, "type": "event", "event": payload}
    ha_ws.ActiveConnection = object

    ha_http = types.ModuleType("homeassistant.components.http")

    class _HomeAssistantView:
        requires_auth = False
        url = ""
        name = ""

    ha_http.HomeAssistantView = _HomeAssistantView

    ha_cam = types.ModuleType("homeassistant.components.camera")

    class _CameraEntityFeature:
        STREAM = 2

    ha_cam.CameraEntityFeature = _CameraEntityFeature
    ha_cam.get_camera_from_entity_id = lambda *_a, **_kw: None

    async def _noop_get_image(*_a, **_kw):
        raise RuntimeError("Camera image unavailable in stub environment")

    ha_cam.async_get_image = _noop_get_image

    ha_core = types.ModuleType("homeassistant.core")
    ha_core.HomeAssistant = object
    ha_core.callback = lambda fn: fn

    ha_auth = types.ModuleType("homeassistant.auth")
    ha_auth_models = types.ModuleType("homeassistant.auth.models")
    ha_auth_models.TOKEN_TYPE_LONG_LIVED_ACCESS_TOKEN = "long_lived_access_token"

    ha_util = types.ModuleType("homeassistant.util")
    ha_dt = types.ModuleType("homeassistant.util.dt")
    ha_dt.now = lambda: _dt.datetime.now(_dt.timezone.utc)
    ha_dt.utcnow = lambda: _dt.datetime.now(_dt.timezone.utc)
    ha_util.dt = ha_dt

    ha_helpers = types.ModuleType("homeassistant.helpers")
    ha_storage = types.ModuleType("homeassistant.helpers.storage")

    class _StubStore:
        def __init__(self, *_a, **_kw) -> None:
            self._data = None

        async def async_load(self):
            return self._data

        async def async_save(self, data) -> None:
            self._data = data

        def async_delay_save(self, data_func, _delay: float) -> None:
            self._data = data_func()

    ha_storage.Store = _StubStore

    vol_mod = types.ModuleType("voluptuous")
    vol_mod.Required = lambda k, **_kw: k
    vol_mod.Optional = lambda k, **_kw: k
    vol_mod.Any = lambda *a: a

    modules.update(
        {
            "homeassistant": ha_mod,
            "homeassistant.components": ha_comp,
            "homeassistant.components.websocket_api": ha_ws,
            "homeassistant.components.http": ha_http,
            "homeassistant.components.camera": ha_cam,
            "homeassistant.core": ha_core,
            "homeassistant.auth": ha_auth,
            "homeassistant.auth.models": ha_auth_models,
            "homeassistant.util": ha_util,
            "homeassistant.util.dt": ha_dt,
            "homeassistant.helpers": ha_helpers,
            "homeassistant.helpers.storage": ha_storage,
            "voluptuous": vol_mod,
        }
    )

    saved = {k: sys.modules.get(k) for k in modules}
    try:
        sys.modules.update(modules)
        yield
    finally:
        for k, old in saved.items():
            if old is None:
                sys.modules.pop(k, None)
            else:
                sys.modules[k] = old
