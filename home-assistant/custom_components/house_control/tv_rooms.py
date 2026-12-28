"""Clean-room TV Room orchestration, power truth policy, keymaps, playback guard & sleep timers."""

from __future__ import annotations

import asyncio
from collections.abc import Awaitable, Callable, Mapping
import re
import time
from typing import Any
from urllib.parse import parse_qs, urlsplit

STREAMER_TYPES: frozenset[str] = frozenset(
    {"apple_tv", "android_tv", "integrated_android_tv", "webos", "generic"}
)
POWER_MODES: frozenset[str] = frozenset({"observed", "inferred", "hybrid"})
FAVORITES_MODES: frozenset[str] = frozenset({"inherit", "extend", "custom"})

ON_STATES: frozenset[str] = frozenset({"on", "playing", "paused", "idle", "buffering"})
OFF_STATES: frozenset[str] = frozenset({"off", "standby"})

MAX_TV_ROOMS = 32
MAX_FAVORITES_PER_LIST = 100
MAX_VOLUME_LIMIT_PCT = 100
DEFAULT_VOLUME_LIMIT_PCT = 75
MIN_VOLUME_LIMIT_PCT = 10

_ENTITY_ID_RE = re.compile(r"^[a-z0-9_]+\.[a-z0-9_]+$")
_ROOM_ID_RE = re.compile(r"^[a-z0-9_-]{1,64}$")
_CHANNEL_NUM_RE = re.compile(r"^[0-9]{1,6}(?:\.[0-9]{1,3})?$")
_YT_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
_ANDROID_PKG_RE = re.compile(r"^[a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+$")

CANONICAL_KEYS: frozenset[str] = frozenset(
    {
        "up",
        "down",
        "left",
        "right",
        "select",
        "select_hold",
        "back",
        "home",
        "menu",
        "play",
        "pause",
        "play_pause",
        "stop",
        "rewind",
        "fast_forward",
        "channel_up",
        "channel_down",
        "guide",
        "info",
        "enter",
        "last",
        *(str(i) for i in range(10)),
    }
)

APPLE_KEYMAP: dict[str, tuple[str, int]] = {
    "up": ("up", 0),
    "down": ("down", 0),
    "left": ("left", 0),
    "right": ("right", 0),
    "select": ("select", 0),
    "select_hold": ("select", 1200),
    "back": ("menu", 0),
    "home": ("home", 0),
    "menu": ("menu", 0),
    "play": ("play", 0),
    "pause": ("pause", 0),
    "play_pause": ("play_pause", 0),
    "stop": ("stop", 0),
    "rewind": ("skip_backward", 0),
    "fast_forward": ("skip_forward", 0),
    "guide": ("top_menu", 0),
}

ANDROID_KEYMAP: dict[str, tuple[str, int]] = {
    "up": ("DPAD_UP", 0),
    "down": ("DPAD_DOWN", 0),
    "left": ("DPAD_LEFT", 0),
    "right": ("DPAD_RIGHT", 0),
    "select": ("DPAD_CENTER", 0),
    "select_hold": ("DPAD_CENTER", 900),
    "back": ("BACK", 0),
    "home": ("HOME", 0),
    "menu": ("MENU", 0),
    "play": ("MEDIA_PLAY", 0),
    "pause": ("MEDIA_PAUSE", 0),
    "play_pause": ("MEDIA_PLAY_PAUSE", 0),
    "stop": ("MEDIA_STOP", 0),
    "rewind": ("MEDIA_REWIND", 0),
    "fast_forward": ("MEDIA_FAST_FORWARD", 0),
    "channel_up": ("CHANNEL_UP", 0),
    "channel_down": ("CHANNEL_DOWN", 0),
    "guide": ("GUIDE", 0),
    "info": ("INFO", 0),
    "enter": ("ENTER", 0),
}


def observed_power(state: str | None, *, unavailable_is_off: bool = False) -> bool | None:
    """Resolve physical power state from an HA entity string, distinguishing unknown."""
    st = str(state or "").strip().lower()
    if st in ON_STATES:
        return True
    if st in OFF_STATES:
        return False
    if st == "unavailable" and unavailable_is_off:
        return False
    return None


def resolve_power(mode: str, observed: bool | None, inferred: bool | None) -> bool | None:
    m = mode if mode in POWER_MODES else "hybrid"
    if m == "observed":
        return observed
    if m == "inferred":
        return inferred
    return observed if observed is not None else inferred


def power_quality(mode: str, observed: bool | None, inferred: bool | None) -> str:
    m = mode if mode in POWER_MODES else "hybrid"
    if m == "observed":
        return "observed" if observed is not None else "unknown"
    if m == "inferred":
        return "inferred" if inferred is not None else "unknown"
    if observed is not None:
        return "observed"
    if inferred is not None:
        return "inferred"
    return "unknown"


def tv_power_truth(
    room: Mapping[str, Any],
    ha_states: Mapping[str, Mapping[str, Any]],
    *,
    inferred_on: bool | None = None,
) -> dict[str, Any]:
    """Compute honest physical screen power vs background streamer state."""
    tv_eid = str(room.get("tv_entity") or "").strip()
    streamer_eid = str(room.get("streamer_media") or "").strip()
    is_integrated = str(room.get("streamer_type") or "") == "integrated_android_tv"
    screen_eid = tv_eid or (streamer_eid if is_integrated else "")
    unavail_is_off = bool(room.get("unavailable_is_off", False))
    mode = str(room.get("power_mode") or "hybrid")

    screen_state = str((ha_states.get(screen_eid) or {}).get("state") or "") if screen_eid else ""
    obs = observed_power(screen_state or None, unavailable_is_off=unavail_is_off) if screen_eid else None
    resolved = resolve_power(mode, obs, inferred_on)
    quality = power_quality(mode, obs, inferred_on)

    streamer_state = str((ha_states.get(streamer_eid) or {}).get("state") or "").lower() if streamer_eid else ""
    streamer_awake = streamer_state in ON_STATES
    awake_while_off = (resolved is False) and bool(tv_eid) and streamer_eid and (tv_eid != streamer_eid) and streamer_awake

    if awake_while_off:
        label = "TV off · Streamer awake"
    elif resolved is True:
        label = "Live"
    elif resolved is False:
        label = "Off"
    else:
        label = "Status unknown"

    return {
        "is_on": resolved,
        "quality": quality,
        "streamer_awake_while_tv_off": bool(awake_while_off),
        "status_label": label,
    }


class ApplePlaybackGuard:
    """Two-sample + cooldown monitor protecting slow HDMI/CEC starts from late pause drops."""

    def __init__(
        self,
        monitor_seconds: float = 0.0,
        *,
        resume_limit: int = 2,
        resume_cooldown: float = 6.0,
    ) -> None:
        self.monitor_seconds = max(0.0, float(monitor_seconds))
        self.resume_limit = max(1, int(resume_limit))
        self.resume_cooldown = max(1.0, float(resume_cooldown))
        self.first_play_at: float | None = None
        self.monitor_until: float | None = None
        self.last_resume_at: float | None = None
        self.resume_count = 0
        self.playing_samples = 0
        self.paused_samples = 0

    def observe(self, state: str, *, now: float, app_active: bool) -> str:
        """Return `'wait'`, `'resume'`, or `'success'`."""
        if not app_active:
            self.playing_samples = 0
            self.paused_samples = 0
            return "wait"

        if state == "playing":
            self.playing_samples += 1
            self.paused_samples = 0
            if self.playing_samples >= 2:
                if self.first_play_at is None:
                    self.first_play_at = now
                    self.monitor_until = now + self.monitor_seconds
                if self.monitor_until is not None and now >= self.monitor_until:
                    return "success"
            return "wait"

        self.playing_samples = 0
        if state != "paused":
            self.paused_samples = 0
            return "wait"

        self.paused_samples += 1
        if self.paused_samples < 2 or self.resume_count >= self.resume_limit:
            return "wait"
        if self.last_resume_at is not None and (now - self.last_resume_at) < self.resume_cooldown:
            return "wait"

        self.resume_count += 1
        self.last_resume_at = now
        self.paused_samples = 0
        if self.monitor_until is not None:
            self.monitor_until = max(self.monitor_until, now + 6.0)
        return "resume"


def extract_youtube_video_id(raw_url: str) -> str | None:
    """Strictly parse a canonical 11-char YouTube video ID from HTTP/HTTPS URLs."""
    txt = str(raw_url or "").strip()
    if len(txt) > 512 or any(ch.isspace() for ch in txt):
        return None
    parts = urlsplit(txt)
    if parts.scheme.lower() not in {"http", "https"} or parts.username or parts.password:
        return None
    host = (parts.hostname or "").lower()
    segs = [s for s in parts.path.strip("/").split("/") if s]
    vid = ""
    if host in {"youtu.be", "www.youtu.be"} and len(segs) == 1:
        vid = segs[0]
    elif host in {"youtube.com", "www.youtube.com", "m.youtube.com"}:
        if segs == ["watch"]:
            vid = parse_qs(parts.query).get("v", [""])[0]
        elif len(segs) == 2 and segs[0] in {"shorts", "live", "embed"}:
            vid = segs[1]
    return vid if _YT_ID_RE.fullmatch(vid) else None


def normalize_favorite_bookmark(raw: Any) -> dict[str, Any]:
    """Validate a household/room TV bookmark (`app` | `youtube` | `channel`)."""
    if not isinstance(raw, dict):
        raise ValueError("TV bookmark must be an object")
    name = str(raw.get("name") or "").strip()[:64]
    if not name or "|" in name or "\n" in name or "\r" in name:
        raise ValueError("Bookmark name must be 1..64 safe characters")
    kind = str(raw.get("kind") or "channel").strip().lower()
    if kind not in {"app", "youtube", "channel"}:
        raise ValueError(f"Unsupported bookmark kind: {kind!r}")

    target = str(raw.get("target") or raw.get("number") or "").strip()
    number = str(raw.get("number") or "").strip()
    aliases_raw = raw.get("aliases") or []
    if isinstance(aliases_raw, str):
        aliases = [a.strip() for a in aliases_raw.split(",") if a.strip()]
    elif isinstance(aliases_raw, list):
        aliases = [str(a).strip() for a in aliases_raw if str(a).strip()]
    else:
        aliases = []
    aliases = [a for a in aliases[:10] if _CHANNEL_NUM_RE.fullmatch(a)]

    if kind == "youtube":
        vid = target if _YT_ID_RE.fullmatch(target) else extract_youtube_video_id(target)
        if not vid:
            raise ValueError("YouTube bookmark requires a valid video ID or youtube.com URL")
        target = vid
    elif kind == "app":
        if not target or len(target) > 120 or any(c in target for c in ";|&$`\n\r"):
            raise ValueError("Invalid streaming app target")
        if "." in target and not _ANDROID_PKG_RE.fullmatch(target):
            raise ValueError(f"Invalid app package identifier: {target!r}")
    else:
        num = target or number
        if not _CHANNEL_NUM_RE.fullmatch(num):
            raise ValueError(f"Channel bookmark requires numeric target, got {num!r}")
        number = num
        target = num

    bid = re.sub(r"[^a-zA-Z0-9_-]+", "_", str(raw.get("id") or f"{kind}_{name.lower()}"))[:64].strip("_") or "bm"
    return {
        "id": bid,
        "name": name,
        "kind": kind,
        "target": target,
        "number": number,
        "aliases": aliases,
    }


def resolve_room_favorites(
    room: Mapping[str, Any],
    household_favorites: list[Mapping[str, Any]],
) -> list[dict[str, Any]]:
    """Merge household shared bookmarks + room overrides dynamically."""
    mode = str(room.get("favorites_mode") or "inherit")
    custom = list(room.get("custom_favorites") or [])
    if mode == "custom":
        base = custom
    elif mode == "extend":
        by_id = {str(item.get("id")): dict(item) for item in household_favorites if isinstance(item, dict)}
        for item in custom:
            if isinstance(item, dict):
                by_id[str(item.get("id"))] = dict(item)
        base = list(by_id.values())
    else:
        base = list(household_favorites)
    return [dict(item) for item in base[:MAX_FAVORITES_PER_LIST]]


def resolve_bookmark_by_query(
    query: str,
    bookmarks: list[Mapping[str, Any]],
) -> dict[str, Any] | None:
    """Resolve an exact channel number, numeric alias, or case-insensitive bookmark name."""
    q = str(query or "").strip()
    if not q:
        return None
    for b in bookmarks:
        if q == str(b.get("id") or "") or q == str(b.get("number") or "") or q == str(b.get("target") or ""):
            return dict(b)
    for b in bookmarks:
        if q in (b.get("aliases") or []):
            return dict(b)
    ql = q.lower()
    for b in bookmarks:
        if ql == str(b.get("name") or "").lower():
            return dict(b)
    for b in bookmarks:
        if ql in str(b.get("name") or "").lower():
            return dict(b)
    return None


def clamp_volume_pct(volume_pct: float, limit_pct: int = DEFAULT_VOLUME_LIMIT_PCT) -> int:
    import math

    limit = max(MIN_VOLUME_LIMIT_PCT, min(MAX_VOLUME_LIMIT_PCT, int(limit_pct)))
    fv = float(volume_pct)
    if not math.isfinite(fv):
        raise ValueError("volume_pct must be finite")
    val = int(round(fv))
    return max(0, min(limit, val))


def normalize_tv_rooms_config(raw: Any) -> dict[str, Any]:
    """Validate and normalize household `tv_rooms` state."""
    if not isinstance(raw, dict):
        raise ValueError("tv_rooms config must be an object")
    raw_rooms = raw.get("rooms") or []
    raw_shared_favs = raw.get("household_favorites") or raw.get("householdFavorites") or []
    if not isinstance(raw_rooms, list) or len(raw_rooms) > MAX_TV_ROOMS:
        raise ValueError(f"Expected up to {MAX_TV_ROOMS} TV rooms")
    if not isinstance(raw_shared_favs, list) or len(raw_shared_favs) > MAX_FAVORITES_PER_LIST:
        raise ValueError(f"Expected up to {MAX_FAVORITES_PER_LIST} household TV bookmarks")

    household_favs = [normalize_favorite_bookmark(b) for b in raw_shared_favs]
    rooms_out: list[dict[str, Any]] = []
    seen_ids: set[str] = set()
    for idx, item in enumerate(raw_rooms):
        if not isinstance(item, dict):
            raise ValueError("TV room entry must be an object")
        rid = str(item.get("room_id") or item.get("roomId") or f"tv_{idx + 1}").strip().lower()
        rid = re.sub(r"[^a-z0-9_-]+", "_", rid)[:64].strip("_") or f"tv_{idx + 1}"
        if rid in seen_ids:
            continue
        seen_ids.add(rid)
        name = str(item.get("name") or rid).strip()[:64]
        area_id = str(item.get("area_id") or item.get("areaId") or "").strip()[:64]
        stype = str(item.get("streamer_type") or item.get("streamerType") or "generic").strip().lower()
        if stype not in STREAMER_TYPES:
            stype = "generic"
        pmode = str(item.get("power_mode") or item.get("powerMode") or "hybrid").strip().lower()
        if pmode not in POWER_MODES:
            pmode = "hybrid"
        fmode = str(item.get("favorites_mode") or item.get("favoritesMode") or "inherit").strip().lower()
        if fmode not in FAVORITES_MODES:
            fmode = "inherit"

        def _opt_eid(k1: str, k2: str) -> str:
            val = str(item.get(k1) or item.get(k2) or "").strip()
            if val and not _ENTITY_ID_RE.fullmatch(val):
                raise ValueError(f"Invalid entity_id {val!r} in TV room {name!r}")
            return val

        custom_raw = item.get("custom_favorites") or item.get("customFavorites") or []
        custom_favs = [normalize_favorite_bookmark(b) for b in list(custom_raw)[:MAX_FAVORITES_PER_LIST]]

        rooms_out.append(
            {
                "room_id": rid,
                "area_id": area_id,
                "name": name,
                "streamer_type": stype,
                "tv_entity": _opt_eid("tv_entity", "tvEntity"),
                "streamer_media": _opt_eid("streamer_media", "streamerMedia"),
                "streamer_remote": _opt_eid("streamer_remote", "streamerRemote"),
                "audio_entity": _opt_eid("audio_entity", "audioEntity"),
                "tv_source": str(item.get("tv_source") or item.get("tvSource") or "").strip()[:64],
                "power_mode": pmode,
                "unavailable_is_off": bool(item.get("unavailable_is_off", item.get("unavailableIsOff", False))),
                "tv_wake_via_streamer_cec": bool(item.get("tv_wake_via_streamer_cec", item.get("tvWakeViaStreamerCec", False))),
                "hdmi_settle_seconds": max(0.0, min(10.0, float(item.get("hdmi_settle_seconds", item.get("hdmiSettleSeconds", 1.5))))),
                "volume_limit_pct": max(MIN_VOLUME_LIMIT_PCT, min(MAX_VOLUME_LIMIT_PCT, int(item.get("volume_limit_pct", item.get("volumeLimitPct", DEFAULT_VOLUME_LIMIT_PCT))))),
                "volume_step_pct": max(1, min(10, int(item.get("volume_step_pct", item.get("volumeStepPct", 3))))),
                "favorites_mode": fmode,
                "custom_favorites": custom_favs,
                "default_channel": str(item.get("default_channel") or item.get("defaultChannel") or "").strip()[:32],
                "guide_pip_enabled": bool(item.get("guide_pip_enabled", item.get("guidePipEnabled", False))),
            }
        )
    return {"rooms": rooms_out, "household_favorites": household_favs}


def translate_tv_key(streamer_type: str, canonical_key: str) -> tuple[str, int] | None:
    """Translate a canonical remote key into platform command + hold ms."""
    k = str(canonical_key or "").strip().lower()
    if k not in CANONICAL_KEYS:
        return None
    if streamer_type == "apple_tv":
        return APPLE_KEYMAP.get(k) or (k, 0)
    return ANDROID_KEYMAP.get(k) or (k.upper(), 0)


class TvRoomManager:
    """Manages per-room cancelable TV commands, volume coalescing/caps & CEC wake verification."""

    def __init__(
        self,
        call_service: Callable[[str, str, dict[str, Any]], Awaitable[None]],
        get_state: Callable[[str], Mapping[str, Any] | None],
    ) -> None:
        self._call = call_service
        self._get_state = get_state
        self._locks: dict[str, asyncio.Lock] = {}
        self._active_tasks: dict[str, asyncio.Task[None]] = {}
        self._vol_pending: dict[str, int] = {}
        self._vol_flush_tasks: dict[str, asyncio.Task[None]] = {}

    def _lock_for(self, room_id: str) -> asyncio.Lock:
        return self._locks.setdefault(room_id, asyncio.Lock())

    async def set_volume_capped(self, room: Mapping[str, Any], target_pct: float, *, debounce_ms: float = 80.0) -> int:
        """Merge rapid volume bursts (80ms) while always clamping below `volume_limit_pct`."""
        rid = str(room.get("room_id") or "")
        clamped = clamp_volume_pct(target_pct, int(room.get("volume_limit_pct", DEFAULT_VOLUME_LIMIT_PCT)))
        target_eid = str(room.get("audio_entity") or room.get("tv_entity") or room.get("streamer_media") or "").strip()
        if not target_eid:
            return clamped
        self._vol_pending[rid] = clamped
        prev_task = self._vol_flush_tasks.pop(rid, None)
        if prev_task and not prev_task.done():
            prev_task.cancel()

        async def _flush() -> None:
            if debounce_ms > 0:
                await asyncio.sleep(debounce_ms / 1000.0)
            pct = self._vol_pending.get(rid, clamped)
            await self._call("media_player", "volume_set", {"entity_id": target_eid, "volume_level": round(pct / 100.0, 3)})

        if debounce_ms <= 0:
            await _flush()
        else:
            self._vol_flush_tasks[rid] = asyncio.create_task(_flush())
        return clamped

    async def send_key(self, room: Mapping[str, Any], key: str) -> bool:
        cmd_pair = translate_tv_key(str(room.get("streamer_type") or "generic"), key)
        if cmd_pair is None:
            return False
        remote_eid = str(room.get("streamer_remote") or "").strip()
        media_eid = str(room.get("streamer_media") or room.get("tv_entity") or "").strip()
        cmd, hold_ms = cmd_pair
        if remote_eid:
            payload: dict[str, Any] = {"entity_id": remote_eid, "command": cmd}
            if hold_ms > 0:
                payload["hold_secs"] = round(hold_ms / 1000.0, 2)
            await self._call("remote", "send_command", payload)
            return True
        if media_eid and key in {"play", "pause", "play_pause", "stop"}:
            svc = {"play": "media_play", "pause": "media_pause", "play_pause": "media_play_pause", "stop": "media_stop"}[key]
            await self._call("media_player", svc, {"entity_id": media_eid})
            return True
        return False

    async def wake_via_cec(self, room: Mapping[str, Any], *, timeout_sec: float = 15.0) -> bool:
        """Fail-closed brand-neutral CEC wake cycle: streamer off -> 2s -> on -> observe physical TV."""
        remote_eid = str(room.get("streamer_remote") or "").strip()
        tv_eid = str(room.get("tv_entity") or "").strip()
        if not remote_eid or not tv_eid:
            return False
        async with self._lock_for(str(room.get("room_id") or "")):
            await self._call("remote", "turn_off", {"entity_id": remote_eid})
            await asyncio.sleep(2.0)
            await self._call("remote", "turn_on", {"entity_id": remote_eid})
            deadline = time.monotonic() + max(2.0, float(timeout_sec))
            while time.monotonic() < deadline:
                st = self._get_state(tv_eid) or {}
                if observed_power(st.get("state")) is True:
                    return True
                await asyncio.sleep(0.5)
            return False

    async def power_off_room(self, room: Mapping[str, Any]) -> None:
        async with self._lock_for(str(room.get("room_id") or "")):
            for key in ("tv_entity", "audio_entity", "streamer_media"):
                eid = str(room.get(key) or "").strip()
                if eid:
                    await self._call("media_player", "turn_off", {"entity_id": eid})
            remote_eid = str(room.get("streamer_remote") or "").strip()
            if remote_eid:
                await self._call("remote", "turn_off", {"entity_id": remote_eid})

    def stop(self) -> None:
        """Cancel all pending debounced volume flush and active room tasks on unload."""
        for task in list(self._vol_flush_tasks.values()):
            if not task.done():
                task.cancel()
        self._vol_flush_tasks.clear()
        for task in list(self._active_tasks.values()):
            if not task.done():
                task.cancel()
        self._active_tasks.clear()
