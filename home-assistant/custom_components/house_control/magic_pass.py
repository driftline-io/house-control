"""Pure-Python Tap-to-Enter Magic Pass capability tokens, action guardrails & HTML portal.

Zero Home Assistant imports so unit tests run directly with `python3 -B -m unittest`.
"""

from __future__ import annotations

import base64
from collections import deque
import hashlib
import hmac
import html
import json
import math
import secrets
import time
from typing import Any

ALLOWED_MAGIC_PASS_ROLES: frozenset[str] = frozenset({"guest", "sitter", "str"})
ALLOWED_MAGIC_PASS_DOMAINS: frozenset[str] = frozenset({"light", "climate", "media_player", "cover"})
ALLOWED_SERVICES_BY_DOMAIN: dict[str, frozenset[str]] = {
    "light": frozenset({"turn_on", "turn_off", "toggle"}),
    "climate": frozenset({"turn_on", "turn_off", "set_temperature", "set_hvac_mode"}),
    "media_player": frozenset({"media_play_pause", "volume_set", "turn_off"}),
    "cover": frozenset({"open_cover", "close_cover", "stop_cover", "set_cover_position"}),
}
BLOCKED_COVER_DEVICE_CLASSES: frozenset[str] = frozenset({"garage", "gate"})
BLOCKED_COVER_NAME_TOKENS: tuple[str, ...] = ("garage", "gate", "driveway", "roller_door", "entry_gate")
MAX_MAGIC_PASSES = 64
MAX_PASS_SESSIONS = 256
MAX_PASS_REQUESTS_PER_IP = 60
PASS_RATE_WINDOW_SEC = 60.0
PASS_SESSION_COOKIE = "hc_mp_session"
MAX_PASS_ACTION_BODY_BYTES = 65_536


def _b64u_encode(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")


def _b64u_decode(text: str) -> bytes:
    pad = "=" * ((4 - len(text) % 4) % 4)
    return base64.urlsafe_b64decode((text + pad).encode("ascii"))


def _sign_token_payload(signing_key_hex: str, payload_b64: str) -> str:
    key = bytes.fromhex(signing_key_hex)
    sig = hmac.new(key, payload_b64.encode("ascii"), hashlib.sha256).digest()
    return _b64u_encode(sig)


def is_blocked_magic_pass_cover(entity_id: str, device_class: str | None = None) -> bool:
    """Block physical perimeter covers (garage doors, entry gates) from guest Magic Passes."""
    dc = str(device_class or "").strip().lower()
    if dc in BLOCKED_COVER_DEVICE_CLASSES:
        return True
    eid_low = str(entity_id or "").strip().lower()
    return any(tok in eid_low for tok in BLOCKED_COVER_NAME_TOKENS)


class MagicPassSessionStore:
    """Bounded in-memory cookie session + CSRF + IP rate-limit store for Magic Pass portals."""

    def __init__(self, max_sessions: int = MAX_PASS_SESSIONS) -> None:
        self._max_sessions = max_sessions
        self._sessions: dict[str, dict[str, Any]] = {}
        self._ip_hits: dict[str, deque[float]] = {}

    def allow_request(self, remote_ip: str, *, limit: int = MAX_PASS_REQUESTS_PER_IP, now_mono: float | None = None) -> bool:
        ts = time.monotonic() if now_mono is None else float(now_mono)
        key = (remote_ip or "unknown")[:64]
        if len(self._ip_hits) > 512:
            stale = [k for k, q in self._ip_hits.items() if not q or (ts - q[-1]) > PASS_RATE_WINDOW_SEC]
            for k in stale:
                self._ip_hits.pop(k, None)
        bucket = self._ip_hits.setdefault(key, deque())
        while bucket and (ts - bucket[0]) > PASS_RATE_WINDOW_SEC:
            bucket.popleft()
        if len(bucket) >= limit:
            return False
        bucket.append(ts)
        return True

    def _prune_expired(self, now_ms: int) -> None:
        for sid in [k for k, v in self._sessions.items() if int(v.get("expires_at_ms", 0)) <= now_ms]:
            self._sessions.pop(sid, None)

    def create_session(self, pass_id: str, token: str, expires_at_ms: int, now_ms: int | None = None) -> tuple[str, str]:
        ts = int(time.time() * 1000) if now_ms is None else int(now_ms)
        self._prune_expired(ts)
        while len(self._sessions) >= self._max_sessions:
            oldest = min(self._sessions.keys(), key=lambda k: int(self._sessions[k].get("created_at_ms", 0)))
            self._sessions.pop(oldest, None)
        sid = secrets.token_urlsafe(32)
        csrf = secrets.token_urlsafe(24)
        self._sessions[sid] = {
            "pass_id": str(pass_id),
            "token": str(token),
            "csrf_token": csrf,
            "created_at_ms": ts,
            "expires_at_ms": int(expires_at_ms),
        }
        return sid, csrf

    def get_session(self, sid: str, now_ms: int | None = None) -> dict[str, Any] | None:
        if not sid:
            return None
        ts = int(time.time() * 1000) if now_ms is None else int(now_ms)
        self._prune_expired(ts)
        sess = self._sessions.get(sid)
        if sess is None or int(sess.get("expires_at_ms", 0)) <= ts:
            self._sessions.pop(sid, None)
            return None
        return dict(sess)

    def verify_csrf(self, sess: dict[str, Any], presented_csrf: str) -> bool:
        expected = str(sess.get("csrf_token") or "")
        given = str(presented_csrf or "").strip()
        return bool(expected and given and hmac.compare_digest(expected, given))

    def drop_session(self, sid: str) -> None:
        self._sessions.pop(sid, None)


def issue_magic_pass(
    signing_key_hex: str,
    raw_spec: dict[str, Any],
    now_ms: int | None = None,
) -> tuple[dict[str, Any], str]:
    """Validate spec, create server record, and sign an expiring HMAC-SHA256 capability token."""
    if not isinstance(raw_spec, dict):
        raise ValueError("Magic Pass spec must be an object")
    if len(signing_key_hex) < 32:
        raise ValueError("Signing key too short")
    role = str(raw_spec.get("role") or "guest").strip().lower()
    if role not in ALLOWED_MAGIC_PASS_ROLES:
        raise ValueError(f"Unsupported role: {role!r}")
    label = str(raw_spec.get("label") or role.title()).strip()[:48] or role.title()
    raw_areas = raw_spec.get("area_ids") or raw_spec.get("areaIds") or []
    if not isinstance(raw_areas, list):
        raise ValueError("area_ids must be a list")
    area_ids = [str(a).strip()[:64] for a in raw_areas if str(a).strip()][:16]
    if not area_ids:
        raise ValueError("At least one room (area_id) is required for a Magic Pass")
    raw_ents = raw_spec.get("entity_ids") or raw_spec.get("entityIds") or []
    entity_ids = (
        [str(e).strip().lower()[:128] for e in raw_ents if "." in str(e)]
        if isinstance(raw_ents, list)
        else []
    )[:64]

    temp_min = float(raw_spec.get("temp_min_c", raw_spec.get("tempMinC", 18.0)))
    temp_max = float(raw_spec.get("temp_max_c", raw_spec.get("tempMaxC", 25.0)))
    if not math.isfinite(temp_min):
        temp_min = 18.0
    if not math.isfinite(temp_max):
        temp_max = 25.0
    temp_min = max(16.0, min(24.0, round(temp_min * 2.0) / 2.0))
    temp_max = max(min(28.0, temp_min + 1.0), min(28.0, round(temp_max * 2.0) / 2.0))

    raw_hours = int(raw_spec.get("duration_hours", raw_spec.get("durationHours", 12)))
    duration_hours = max(1, min(336, raw_hours))

    ref_ms = int(time.time() * 1000) if now_ms is None else int(now_ms)
    expires_at_ms = ref_ms + duration_hours * 3_600_000
    pass_id = secrets.token_urlsafe(9)

    record = {
        "pass_id": pass_id,
        "label": label,
        "role": role,
        "area_ids": list(dict.fromkeys(area_ids)),
        "entity_ids": list(dict.fromkeys(entity_ids)),
        "temp_min_c": temp_min,
        "temp_max_c": temp_max,
        "wifi_ssid": str(raw_spec.get("wifi_ssid") or raw_spec.get("wifiSsid") or "").strip()[:64],
        "wifi_password": str(raw_spec.get("wifi_password") or raw_spec.get("wifiPassword") or "").strip()[:64],
        "welcome_note": str(raw_spec.get("welcome_note") or raw_spec.get("welcomeNote") or "").strip()[:240],
        "checkout_sweep": bool(raw_spec.get("checkout_sweep", raw_spec.get("checkoutSweep", True))),
        "created_at_ms": ref_ms,
        "expires_at_ms": expires_at_ms,
        "revoked": False,
        "checked_out": False,
        "asleep_marked_at_ms": 0,
    }

    payload_b64 = _b64u_encode(json.dumps({"id": pass_id, "exp": expires_at_ms}, separators=(",", ":")).encode("utf-8"))
    sig_b64 = _sign_token_payload(signing_key_hex, payload_b64)
    return record, f"hc1.{payload_b64}.{sig_b64}"


def verify_magic_pass(
    signing_key_hex: str,
    passes: dict[str, dict[str, Any]],
    token: str,
    now_ms: int | None = None,
) -> tuple[dict[str, Any] | None, str]:
    """Fail-closed HMAC-SHA256 + revocation + expiry verifier for Magic Pass tokens."""
    if not token or not isinstance(token, str) or not signing_key_hex:
        return None, "Missing pass token"
    parts = token.strip().split(".")
    if len(parts) != 3 or parts[0] != "hc1":
        return None, "Invalid pass format"
    payload_b64, presented_sig = parts[1], parts[2]
    try:
        expected_sig = _sign_token_payload(signing_key_hex, payload_b64)
    except ValueError:
        return None, "Invalid signing key"
    if not hmac.compare_digest(expected_sig, presented_sig):
        return None, "Invalid pass signature"
    try:
        payload = json.loads(_b64u_decode(payload_b64).decode("utf-8"))
    except (ValueError, UnicodeDecodeError):
        return None, "Malformed pass payload"
    pass_id = str(payload.get("id") or "")
    rec = (passes or {}).get(pass_id)
    if not isinstance(rec, dict):
        return None, "Pass not found"
    if rec.get("revoked"):
        return None, "Pass revoked"
    if rec.get("checked_out"):
        return None, "Guest checked out"
    ref_ms = int(time.time() * 1000) if now_ms is None else int(now_ms)
    exp_ms = int(rec.get("expires_at_ms") or 0)
    if exp_ms <= 0 or ref_ms > exp_ms:
        return None, "Pass expired"
    return rec, ""


def authorize_magic_pass_action(
    pass_rec: dict[str, Any],
    domain: str,
    service: str,
    entity_id: str,
    data: dict[str, Any] | None,
    entity_area_id: str | None,
    *,
    entity_device_class: str | None = None,
) -> tuple[bool, dict[str, Any], str]:
    """Enforce domain, service, room, entity, perimeter-cover & climate/volume guardrails."""
    dom = str(domain or "").strip().lower()
    svc = str(service or "").strip().lower()
    eid = str(entity_id or "").strip().lower()
    if dom not in ALLOWED_MAGIC_PASS_DOMAINS:
        return False, {}, f"Domain '{dom}' is blocked on Magic Passes"
    if svc not in ALLOWED_SERVICES_BY_DOMAIN.get(dom, frozenset()):
        return False, {}, f"Service '{dom}.{svc}' is blocked on Magic Passes"
    if not eid.startswith(f"{dom}."):
        return False, {}, "Entity domain mismatch"
    if dom == "cover" and is_blocked_magic_pass_cover(eid, entity_device_class):
        return False, {}, "Garage and gate covers are blocked on Magic Passes"

    allowed_areas = {str(a).strip().lower() for a in (pass_rec.get("area_ids") or []) if str(a).strip()}
    norm_area = str(entity_area_id or "").strip().lower()
    if not norm_area or norm_area not in allowed_areas:
        return False, {}, "Room is outside this Magic Pass"

    allowed_ents = {str(e).strip().lower() for e in (pass_rec.get("entity_ids") or []) if str(e).strip()}
    if allowed_ents and eid not in allowed_ents:
        return False, {}, "Device is outside this Magic Pass"

    raw_data = data if isinstance(data, dict) else {}
    safe_data: dict[str, Any] = {"entity_id": eid}
    if dom == "climate" and svc == "set_temperature":
        try:
            temp = float(raw_data.get("temperature"))
            if not math.isfinite(temp):
                return False, {}, "Invalid temperature"
        except (TypeError, ValueError):
            return False, {}, "Invalid temperature"
        tmin = float(pass_rec.get("temp_min_c", 18.0))
        tmax = float(pass_rec.get("temp_max_c", 25.0))
        safe_data["temperature"] = round(max(tmin, min(tmax, temp)) * 2.0) / 2.0
    elif dom == "climate" and svc == "set_hvac_mode":
        mode = str(raw_data.get("hvac_mode") or "").strip().lower()
        if mode not in ("off", "heat", "cool", "heat_cool", "auto", "fan_only", "dry"):
            return False, {}, "Invalid HVAC mode"
        safe_data["hvac_mode"] = mode
    elif dom == "light" and svc == "turn_on":
        for key in ("brightness_pct", "brightness", "color_temp_kelvin"):
            if key in raw_data and isinstance(raw_data[key], (int, float)) and not isinstance(raw_data[key], bool):
                val = int(raw_data[key])
                if key == "brightness_pct":
                    safe_data[key] = max(1, min(100, val))
                elif key == "brightness":
                    safe_data[key] = max(1, min(255, val))
                elif key == "color_temp_kelvin":
                    safe_data[key] = max(1800, min(6500, val))
    elif dom == "media_player" and svc == "volume_set":
        try:
            lvl = float(raw_data.get("volume_level", 0.3))
            if not math.isfinite(lvl):
                return False, {}, "Invalid volume"
        except (TypeError, ValueError):
            return False, {}, "Invalid volume"
        safe_data["volume_level"] = round(max(0.0, min(0.75, lvl)), 2)
    elif dom == "cover" and svc == "set_cover_position":
        try:
            pos = int(round(float(raw_data.get("position", 50))))
        except (TypeError, ValueError):
            return False, {}, "Invalid cover position"
        safe_data["position"] = max(0, min(100, pos))
    return True, safe_data, ""


def public_pass_summary(rec: dict[str, Any]) -> dict[str, Any]:
    """Return metadata-only pass summary safe for admin UI (never includes Wi-Fi password)."""
    return {
        "pass_id": str(rec.get("pass_id") or ""),
        "label": str(rec.get("label") or ""),
        "role": str(rec.get("role") or "guest"),
        "area_ids": list(rec.get("area_ids") or []),
        "temp_min_c": float(rec.get("temp_min_c", 18.0)),
        "temp_max_c": float(rec.get("temp_max_c", 25.0)),
        "expires_at_ms": int(rec.get("expires_at_ms") or 0),
        "created_at_ms": int(rec.get("created_at_ms") or 0),
        "revoked": bool(rec.get("revoked")),
        "checked_out": bool(rec.get("checked_out")),
        "asleep_marked_at_ms": int(rec.get("asleep_marked_at_ms") or 0),
    }


def render_magic_pass_html(
    pass_rec: dict[str, Any],
    scoped_entities: list[dict[str, Any]],
    _token_unused: str = "",
    home_name: str = "Welcome",
    *,
    csrf_token: str = "",
    csp_nonce: str = "",
) -> str:
    """Render a zero-install, XSS-escaped, nonce-CSP portal without bearer tokens or inline handlers."""
    safe_home = html.escape(home_name or "Welcome")
    safe_label = html.escape(str(pass_rec.get("label") or "Guest Pass"))
    safe_note = html.escape(str(pass_rec.get("welcome_note") or ""))
    safe_ssid = html.escape(str(pass_rec.get("wifi_ssid") or ""))
    safe_pass = html.escape(str(pass_rec.get("wifi_password") or ""))
    safe_csrf = html.escape(csrf_token or secrets.token_urlsafe(18))
    safe_nonce = html.escape(csp_nonce or secrets.token_urlsafe(18))
    tmin = float(pass_rec.get("temp_min_c", 18.0))
    tmax = float(pass_rec.get("temp_max_c", 25.0))
    role = str(pass_rec.get("role") or "guest")

    wifi_html = ""
    if safe_ssid:
        pwd_line = f"<div class='meta'>Password: <strong>{safe_pass}</strong></div>" if safe_pass else ""
        wifi_html = f"<section class='card'><div class='eyebrow'>GUEST WI-FI</div><div class='title'>{safe_ssid}</div>{pwd_line}</section>"

    controls_html_parts: list[str] = []
    for ent in scoped_entities:
        eid = str(ent.get("entity_id") or "")
        dom = eid.split(".", 1)[0]
        if dom not in ALLOWED_MAGIC_PASS_DOMAINS:
            continue
        if dom == "cover" and is_blocked_magic_pass_cover(eid, ent.get("device_class")):
            continue
        ename = html.escape(str(ent.get("name") or eid))
        estate = html.escape(str(ent.get("state") or ""))
        seid = html.escape(eid)
        if dom == "light":
            controls_html_parts.append(
                f"<div class='row'><div><strong>{ename}</strong><div class='meta'>{estate}</div></div>"
                f"<button type='button' data-action='service' data-domain='light' data-service='toggle' data-entity='{seid}'>Toggle</button></div>"
            )
        elif dom == "climate":
            cur_t = ent.get("temperature")
            cur_val = float(cur_t) if isinstance(cur_t, (int, float)) else (tmin + tmax) / 2.0
            cur_val = max(tmin, min(tmax, cur_val))
            controls_html_parts.append(
                f"<div class='row'><div><strong>{ename}</strong><div class='meta'>{estate} · {cur_val:.1f}°C ({tmin:.0f}–{tmax:.0f}°C)</div></div>"
                f"<div class='btns'>"
                f"<button type='button' data-action='service' data-domain='climate' data-service='set_temperature' data-entity='{seid}' data-temp='{max(tmin, cur_val - 1.0):.1f}'>−</button>"
                f"<button type='button' data-action='service' data-domain='climate' data-service='set_temperature' data-entity='{seid}' data-temp='{min(tmax, cur_val + 1.0):.1f}'>+</button>"
                f"<button type='button' data-action='service' data-domain='climate' data-service='turn_off' data-entity='{seid}'>Off</button>"
                f"</div></div>"
            )
        elif dom == "cover":
            controls_html_parts.append(
                f"<div class='row'><div><strong>{ename}</strong><div class='meta'>{estate}</div></div>"
                f"<div class='btns'>"
                f"<button type='button' data-action='service' data-domain='cover' data-service='open_cover' data-entity='{seid}'>Open</button>"
                f"<button type='button' data-action='service' data-domain='cover' data-service='close_cover' data-entity='{seid}'>Close</button>"
                f"</div></div>"
            )
        elif dom == "media_player":
            controls_html_parts.append(
                f"<div class='row'><div><strong>{ename}</strong><div class='meta'>{estate}</div></div>"
                f"<button type='button' data-action='service' data-domain='media_player' data-service='media_play_pause' data-entity='{seid}'>Play / Pause</button></div>"
            )
    controls_block = "".join(controls_html_parts) or "<div class='meta'>No devices configured for this pass.</div>"
    asleep_btn = (
        "<button type='button' class='secondary' data-action='asleep'>Kids are asleep ✓</button>"
        if role == "sitter"
        else ""
    )

    return f"""<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="hc-csrf" content="{safe_csrf}">
<meta name="referrer" content="no-referrer">
<title>{safe_home} — {safe_label}</title>
<style nonce="{safe_nonce}">
body{{font-family:system-ui,-apple-system,sans-serif;background:#f4f5f7;color:#111315;margin:0;padding:20px;max-width:520px;margin-inline:auto}}
.card{{background:#fff;border:1px solid #e2e4e8;border-radius:18px;padding:16px;margin-bottom:14px}}
.eyebrow{{font-size:11px;letter-spacing:.12em;color:#626770;font-weight:700;margin-bottom:4px}}
.title{{font-size:18px;font-weight:600}}
.meta{{font-size:13px;color:#52565e;margin-top:2px}}
.row{{display:flex;justify-content:space-between;align-items:center;gap:10px;padding:10px 0;border-bottom:1px solid #eff0f2}}
.row:last-child{{border-bottom:none}}
.btns{{display:flex;gap:6px}}
button{{background:#2155db;color:#fff;border:none;border-radius:999px;padding:8px 14px;font-weight:600;cursor:pointer}}
button.secondary{{background:#119b67;width:100%;margin-top:8px;padding:12px}}
button.checkout{{background:#eff0f2;color:#111315;width:100%;margin-top:8px;padding:12px}}
#msg{{font-size:13px;color:#119b67;min-height:20px;margin-top:8px}}
</style></head><body>
<section class='card'><div class='eyebrow'>{safe_home}</div><div class='title'>{safe_label}</div><div class='meta'>{safe_note}</div></section>
{wifi_html}
<section class='card'><div class='eyebrow'>ROOM CONTROLS</div>{controls_block}<div id='msg'></div></section>
<section class='card'>{asleep_btn}<button type='button' class='checkout' data-action='checkout'>Checked out — End pass</button></section>
<script nonce="{safe_nonce}">
const ACTION_URL = '/api/house_control/pass/action';
const CSRF = (document.querySelector('meta[name="hc-csrf"]') || {{}}).content || '';
async function postAction(body) {{
  const el = document.getElementById('msg');
  try {{
    const r = await fetch(ACTION_URL, {{
      method: 'POST',
      credentials: 'same-origin',
      headers: {{'Content-Type': 'application/json', 'X-HC-CSRF': CSRF}},
      body: JSON.stringify(body)
    }});
    const j = await r.json();
    el.style.color = r.ok ? '#119b67' : '#d93832';
    el.textContent = r.ok ? (j.message || 'Done') : (j.error || 'Action refused');
    if (r.ok && body.action === 'checkout') setTimeout(() => location.reload(), 600);
  }} catch (e) {{
    el.style.color = '#d93832';
    el.textContent = 'Connection error';
  }}
}}
document.addEventListener('click', (ev) => {{
  const btn = ev.target.closest('button[data-action]');
  if (!btn) return;
  const act = btn.dataset.action;
  if (act === 'service') {{
    const data = {{}};
    if (btn.dataset.temp !== undefined) data.temperature = Number(btn.dataset.temp);
    postAction({{action:'service', domain: btn.dataset.domain, service: btn.dataset.service, entity_id: btn.dataset.entity, data}});
  }} else {{
    postAction({{action: act}});
  }}
}});
</script></body></html>"""
