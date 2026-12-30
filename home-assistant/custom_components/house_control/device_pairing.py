"""One-time 10-minute admin QR device pairing and per-device HA token lifecycle."""

from __future__ import annotations

from collections import deque
from dataclasses import dataclass
from datetime import timedelta
import secrets
import time
from typing import Any, Awaitable, Callable
from urllib.parse import quote

from homeassistant.auth.models import TOKEN_TYPE_LONG_LIVED_ACCESS_TOKEN
from homeassistant.core import HomeAssistant
from homeassistant.util import dt as dt_util

PAIRING_CODE_TTL_SEC = 600
REGISTRATION_TIMEOUT_MS = 600_000
TOKEN_LIFETIME = timedelta(days=3650)
MAX_EXCHANGE_ATTEMPTS_PER_IP = 10
EXCHANGE_WINDOW_SEC = 300.0


@dataclass
class _PairingCodeEntry:
    user_id: str
    expires_at_ms: int
    base_url: str


class DevicePairingManager:
    """Issues single-use pairing codes that exchange once for revocable HA LLATs."""

    def __init__(
        self,
        hass: HomeAssistant,
        state: Any,
        save: Callable[[], Awaitable[None]],
        notify: Callable[[list[str]], None],
    ) -> None:
        self._hass = hass
        self._state = state
        self._save = save
        self._notify = notify
        self._codes: dict[str, _PairingCodeEntry] = {}
        self._ip_attempts: dict[str, deque[float]] = {}

    def _drop_expired_codes(self, now_ms: int) -> None:
        for code in [c for c, entry in self._codes.items() if entry.expires_at_ms <= now_ms]:
            self._codes.pop(code, None)

    def _check_rate_limit(self, remote_ip: str) -> bool:
        now = time.monotonic()
        bucket = self._ip_attempts.setdefault(remote_ip or "unknown", deque())
        while bucket and (now - bucket[0]) > EXCHANGE_WINDOW_SEC:
            bucket.popleft()
        if len(bucket) >= MAX_EXCHANGE_ATTEMPTS_PER_IP:
            return False
        bucket.append(now)
        return True

    def create_code(self, user_id: str, base_url: str, now_ms: int | None = None) -> dict[str, Any]:
        ts = int(now_ms if now_ms is not None else time.time() * 1000)
        self._drop_expired_codes(ts)
        clean_url = (base_url or "").strip().rstrip("/")
        if not clean_url or not (clean_url.startswith("https://") or clean_url.startswith("http://")):
            raise ValueError("Invalid base URL")
        code = secrets.token_urlsafe(32)
        expires_at_ms = ts + PAIRING_CODE_TTL_SEC * 1000
        self._codes[code] = _PairingCodeEntry(user_id=user_id, expires_at_ms=expires_at_ms, base_url=clean_url)
        deep_link = f"housecontrol://pair?url={quote(clean_url, safe='')}&code={code}"
        return {
            "code": code,
            "url": clean_url,
            "deep_link": deep_link,
            "expires_at_ms": expires_at_ms,
        }

    async def async_exchange(
        self,
        code: str,
        device_name: str,
        remote_ip: str = "",
        now_ms: int | None = None,
    ) -> tuple[str, dict[str, Any] | None]:
        """Returns ('ok', payload), ('rate_limited', None), or ('invalid', None)."""
        if not self._check_rate_limit(remote_ip):
            return "rate_limited", None
        ts = int(now_ms if now_ms is not None else time.time() * 1000)
        self._drop_expired_codes(ts)
        entry = self._codes.pop((code or "").strip(), None)
        if entry is None or entry.expires_at_ms <= ts:
            return "invalid", None
        user = await self._hass.auth.async_get_user(entry.user_id)
        if user is None or not user.is_active:
            return "invalid", None
        clean_name = (device_name or "House Control Device").strip()[:64] or "House Control Device"
        stamp = dt_util.now().strftime("%Y-%m-%d %H:%M:%S")
        existing_names = {tok.client_name for tok in getattr(user, "refresh_tokens", {}).values()}
        client_name = f"House Control: {clean_name} ({stamp})"
        suffix = 2
        while client_name in existing_names:
            client_name = f"House Control: {clean_name} ({stamp}, {suffix})"
            suffix += 1
        refresh_token = await self._hass.auth.async_create_refresh_token(
            user,
            client_name=client_name,
            client_icon="mdi:cellphone-check",
            token_type=TOKEN_TYPE_LONG_LIVED_ACCESS_TOKEN,
            access_token_expiration=TOKEN_LIFETIME,
        )
        access_token = self._hass.auth.async_create_access_token(refresh_token)
        pending = self._state.data.setdefault("paired_devices_pending", {})
        pending[str(refresh_token.id)] = {
            "refresh_token_id": str(refresh_token.id),
            "user_id": str(entry.user_id),
            "device_name": clean_name,
            "created_at_ms": ts,
        }
        await self._save()
        home_name = str(getattr(getattr(self._hass, "config", None), "location_name", "") or "Home")
        return "ok", {
            "access_token": access_token,
            "user_id": str(entry.user_id),
            "refresh_token_id": str(refresh_token.id),
            "home_name": home_name,
            "url": entry.base_url,
        }

    async def async_register_device(
        self,
        *,
        device_id: str,
        refresh_token_id: str | None,
        name: str,
        platform: str,
        user_id: str,
        push_endpoint: str = "",
        push_secret: str = "",
        now_ms: int | None = None,
    ) -> dict[str, Any]:
        ts = int(now_ms if now_ms is not None else time.time() * 1000)
        did = (device_id or "").strip()[:80]
        if not did:
            raise ValueError("device_id required")
        revoked = set(self._state.data.get("revoked_device_ids") or [])
        if did in revoked:
            raise PermissionError("Device has been revoked")
        pending = self._state.data.setdefault("paired_devices_pending", {})
        if refresh_token_id:
            pending.pop(str(refresh_token_id), None)
        devices = self._state.data.setdefault("paired_devices", {})
        record = {
            "device_id": did,
            "name": (name or did).strip()[:64],
            "platform": "ios" if platform.lower() == "ios" else "android",
            "user_id": str(user_id),
            "refresh_token_id": str(refresh_token_id or ""),
            "push_endpoint": (push_endpoint or "").strip()[:1000],
            "push_secret": (push_secret or "").strip()[:128],
            "paired_at_ms": int((devices.get(did) or {}).get("paired_at_ms") or ts),
            "last_seen_ms": ts,
        }
        devices[did] = record
        await self._save()
        return self.public_device(record)

    def list_devices(self) -> list[dict[str, Any]]:
        devices = self._state.data.get("paired_devices") or {}
        return [
            self.public_device(v)
            for v in sorted(devices.values(), key=lambda x: int(x.get("last_seen_ms", 0)), reverse=True)
            if isinstance(v, dict)
        ]

    @staticmethod
    def public_device(rec: dict[str, Any]) -> dict[str, Any]:
        return {
            "device_id": str(rec.get("device_id") or ""),
            "name": str(rec.get("name") or ""),
            "platform": str(rec.get("platform") or "android"),
            "user_id": str(rec.get("user_id") or ""),
            "has_push": bool(rec.get("push_endpoint")),
            "paired_at_ms": int(rec.get("paired_at_ms", 0)),
            "last_seen_ms": int(rec.get("last_seen_ms", 0)),
        }

    async def async_sweep_orphan_tokens(self, now_ms: int | None = None) -> int:
        ts = int(now_ms if now_ms is not None else time.time() * 1000)
        pending = self._state.data.setdefault("paired_devices_pending", {})
        removed = 0
        for tid in list(pending.keys()):
            item = pending.get(tid) or {}
            created_ms = int(item.get("created_at_ms", 0))
            if (ts - created_ms) < REGISTRATION_TIMEOUT_MS:
                continue
            token = self._hass.auth.async_get_refresh_token(tid)
            if token is not None:
                self._hass.auth.async_remove_refresh_token(token)
            pending.pop(tid, None)
            removed += 1
        if removed:
            await self._save()
        return removed

    async def async_revoke_device(self, device_id: str) -> bool:
        devices = self._state.data.setdefault("paired_devices", {})
        rec = devices.pop(device_id, None)
        if rec is None:
            return False
        tid = str(rec.get("refresh_token_id") or "")
        if tid:
            token = self._hass.auth.async_get_refresh_token(tid)
            if token is not None:
                self._hass.auth.async_remove_refresh_token(token)
        revoked = list(self._state.data.get("revoked_device_ids") or [])
        if device_id not in revoked:
            revoked.append(device_id)
        self._state.data["revoked_device_ids"] = revoked[-200:]
        await self._save()
        return True
