"""One-time 10-minute admin QR device pairing and per-device HA token lifecycle."""

from __future__ import annotations

import asyncio
import base64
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

from .push_security import is_safe_push_endpoint

PAIRING_CODE_TTL_SEC = 600
REGISTRATION_TIMEOUT_MS = 600_000
TOKEN_LIFETIME = timedelta(days=90)
MAX_PAIRED_DEVICES = 32
MAX_EXCHANGE_ATTEMPTS_PER_IP = 10
EXCHANGE_WINDOW_SEC = 300.0


@dataclass
class _PairingCodeEntry:
    user_id: str
    expires_at_ms: int
    base_url: str


def _validate_push_e2e_key(raw_key: str) -> str:
    clean = (raw_key or "").strip()
    if not clean:
        return ""
    try:
        decoded = base64.b64decode(clean, validate=True)
    except Exception as err:
        raise ValueError("Invalid push_e2e_key encoding") from err
    if len(decoded) != 32:
        raise ValueError("Invalid push_e2e_key length (expected 32 bytes)")
    return clean


class DevicePairingManager:
    """Issues single-use pairing codes that exchange once for revocable 90-day HA LLATs."""

    def __init__(
        self,
        hass: HomeAssistant,
        state: Any,
        save: Callable[[], Awaitable[None]],
        notify: Callable[[list[str]], None],
        lock: asyncio.Lock | None = None,
    ) -> None:
        self._hass = hass
        self._state = state
        self._save = save
        self._notify = notify
        self._lock = lock if lock is not None else asyncio.Lock()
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

    async def _mint_token(self, user: Any, clean_name: str) -> tuple[Any, str]:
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
        return refresh_token, access_token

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
        async with self._lock:
            refresh_token, access_token = await self._mint_token(user, clean_name)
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
            "expires_in_days": TOKEN_LIFETIME.days,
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
        push_e2e_key: str = "",
        is_admin: bool = False,
        now_ms: int | None = None,
    ) -> dict[str, Any]:
        ts = int(now_ms if now_ms is not None else time.time() * 1000)
        did = (device_id or "").strip()[:80]
        if not did:
            raise ValueError("device_id required")
        clean_endpoint = (push_endpoint or "").strip()[:1000]
        if clean_endpoint and not is_safe_push_endpoint(clean_endpoint):
            raise ValueError("Disallowed push endpoint")
        clean_e2e_key = _validate_push_e2e_key(push_e2e_key)
        clean_secret = (push_secret or "").strip()[:128]

        async with self._lock:
            revoked = set(self._state.data.get("revoked_device_ids") or [])
            if did in revoked:
                raise PermissionError("Device has been revoked")
            devices = self._state.data.setdefault("paired_devices", {})
            existing = devices.get(did)
            if isinstance(existing, dict):
                owner_id = str(existing.get("user_id") or "")
                if owner_id and owner_id != str(user_id) and not is_admin:
                    raise PermissionError("Device is already registered to another user")
            elif len(devices) >= MAX_PAIRED_DEVICES:
                raise ValueError("Maximum paired device limit reached")

            pending = self._state.data.setdefault("paired_devices_pending", {})
            if refresh_token_id:
                pending.pop(str(refresh_token_id), None)

            prev = existing if isinstance(existing, dict) else {}
            record = {
                "device_id": did,
                "name": (name or did).strip()[:64],
                "platform": "ios" if platform.lower() == "ios" else "android",
                "user_id": str(user_id),
                "refresh_token_id": str(refresh_token_id or prev.get("refresh_token_id") or ""),
                "push_endpoint": clean_endpoint or str(prev.get("push_endpoint") or ""),
                "push_secret": clean_secret or str(prev.get("push_secret") or ""),
                "push_e2e_key": clean_e2e_key or str(prev.get("push_e2e_key") or ""),
                "paired_at_ms": int(prev.get("paired_at_ms") or ts),
                "last_seen_ms": ts,
            }
            devices[did] = record
            await self._save()
            return self.public_device(record)

    async def async_renew_token(
        self,
        *,
        device_id: str,
        user_id: str,
        current_refresh_token_id: str | None = None,
        is_admin: bool = False,
        now_ms: int | None = None,
    ) -> dict[str, Any]:
        """Silently rotate a paired device's 90-day LLAT and revoke the previous token."""
        ts = int(now_ms if now_ms is not None else time.time() * 1000)
        did = (device_id or "").strip()[:80]
        async with self._lock:
            revoked = set(self._state.data.get("revoked_device_ids") or [])
            if did in revoked:
                raise PermissionError("Device has been revoked")
            devices = self._state.data.setdefault("paired_devices", {})
            rec = devices.get(did)
            if not isinstance(rec, dict):
                raise ValueError("Paired device not found")
            owner_id = str(rec.get("user_id") or "")
            if not is_admin and owner_id != str(user_id):
                raise PermissionError("Cannot renew another user's device token")
            old_tid = str(rec.get("refresh_token_id") or "")
            if current_refresh_token_id and old_tid and str(current_refresh_token_id) != old_tid and not is_admin:
                raise PermissionError("Token mismatch for device renewal")
            user = await self._hass.auth.async_get_user(owner_id or str(user_id))
            if user is None or not user.is_active:
                raise PermissionError("User inactive")
            new_tok, access_token = await self._mint_token(user, str(rec.get("name") or did))
            if old_tid and old_tid != str(new_tok.id):
                prev_tok = self._hass.auth.async_get_refresh_token(old_tid)
                if prev_tok is not None:
                    self._hass.auth.async_remove_refresh_token(prev_tok)
            rec["refresh_token_id"] = str(new_tok.id)
            rec["last_seen_ms"] = ts
            await self._save()
            return {
                "access_token": access_token,
                "refresh_token_id": str(new_tok.id),
                "expires_in_days": TOKEN_LIFETIME.days,
            }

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
            "has_e2e_push": bool(rec.get("push_e2e_key")),
            "paired_at_ms": int(rec.get("paired_at_ms", 0)),
            "last_seen_ms": int(rec.get("last_seen_ms", 0)),
        }

    async def async_sweep_orphan_tokens(self, now_ms: int | None = None) -> int:
        ts = int(now_ms if now_ms is not None else time.time() * 1000)
        removed = 0
        async with self._lock:
            pending = self._state.data.setdefault("paired_devices_pending", {})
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
        async with self._lock:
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
