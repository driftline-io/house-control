"""Tap-to-Enter Magic Pass WS handlers and hardened HttpOnly-cookie HTTP portal/action views."""

from __future__ import annotations

import hmac
import secrets
from typing import Any
from urllib.parse import urlparse

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import HomeAssistant, callback

from .const import DOMAIN
from .magic_pass import (
    ALLOWED_MAGIC_PASS_DOMAINS,
    MAX_PASS_ACTION_BODY_BYTES,
    PASS_SESSION_COOKIE,
    MagicPassSessionStore,
    authorize_magic_pass_action,
    is_blocked_magic_pass_cover,
    public_pass_summary,
    render_magic_pass_html,
    verify_magic_pass,
)
from .state_tx import state_transaction
from .ws_common import HomeAssistantView, _get_runtime, _is_admin, _resolve_entity_area_id


def _session_store(runtime: dict[str, Any]) -> MagicPassSessionStore:
    store = runtime.get("magic_pass_sessions")
    if store is None:
        store = MagicPassSessionStore()
        runtime["magic_pass_sessions"] = store
    return store


def _is_https_request(request: Any) -> bool:
    if getattr(request, "secure", False):
        return True
    proto = str(request.headers.get("X-Forwarded-Proto", "") or "").lower()
    return proto == "https"


def _is_same_origin(request: Any) -> bool:
    origin = str(request.headers.get("Origin", "") or "").strip()
    if not origin:
        return True
    host = str(request.headers.get("Host", "") or "").strip().lower()
    if not host:
        return False
    parsed = urlparse(origin)
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        return False
    return hmac.compare_digest(parsed.netloc.lower(), host)


@websocket_api.websocket_command({vol.Required("type"): "house_control/issue_magic_pass", vol.Required("spec"): dict})
@websocket_api.async_response
async def ws_issue_magic_pass(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    try:
        async with state_transaction(runtime, changed=["magic_passes"], immediate=True) as _tx:
            rec, token = runtime["state"].issue_magic_pass(msg["spec"])
    except (ValueError, TypeError, OverflowError) as err:
        connection.send_error(msg["id"], "invalid_format", str(err))
        return
    connection.send_result(msg["id"], {"pass": public_pass_summary(rec), "token": token, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/revoke_magic_pass", vol.Required("pass_id"): str})
@websocket_api.async_response
async def ws_revoke_magic_pass(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    async with state_transaction(runtime, immediate=True) as tx:
        ok = runtime["state"].revoke_magic_pass(str(msg["pass_id"]))
        if ok:
            tx.mark("magic_passes")
    connection.send_result(msg["id"], {"ok": ok, "version": runtime["state"].data["version"]})


@websocket_api.websocket_command({vol.Required("type"): "house_control/list_magic_passes"})
@callback
def ws_list_magic_passes(hass: HomeAssistant, connection: websocket_api.ActiveConnection, msg: dict[str, Any]) -> None:
    if not _is_admin(connection):
        connection.send_error(msg["id"], "unauthorized", "Admin required")
        return
    runtime = _get_runtime(hass, connection, msg["id"])
    if runtime is None:
        return
    passes = [public_pass_summary(v) for v in (runtime["state"].data.get("magic_passes") or {}).values() if isinstance(v, dict)]
    connection.send_result(msg["id"], {"magic_passes": passes})


async def process_magic_pass_action(hass: HomeAssistant, token: str, payload: dict[str, Any]) -> tuple[int, dict[str, Any]]:
    runtime = hass.data.get(DOMAIN)
    if not runtime:
        return 503, {"error": "not_loaded"}
    state = runtime["state"]
    rec, err = verify_magic_pass(str(state.data.get("magic_pass_secret_hex") or ""), state.data.get("magic_passes") or {}, token)
    if rec is None:
        return 403, {"error": err}
    action = str((payload or {}).get("action") or "").strip().lower()
    if action == "asleep":
        async with state_transaction(runtime, changed=["magic_passes"]) as _tx:
            state.mark_magic_pass_asleep(rec["pass_id"])
        if hasattr(hass, "bus") and hasattr(hass.bus, "async_fire"):
            hass.bus.async_fire("house_control_magic_pass_event", {"pass_id": rec["pass_id"], "event": "asleep", "label": rec.get("label")})
        return 200, {"ok": True, "message": "Marked kids asleep ✓"}
    if action == "checkout":
        async with state_transaction(runtime, changed=["magic_passes"], immediate=True) as _tx:
            ended = state.mark_magic_pass_checkout(rec["pass_id"])
        if ended and ended.get("checkout_sweep", True):
            area_set = {str(a).strip().lower() for a in (ended.get("area_ids") or [])}
            ent_allow = {str(e).strip().lower() for e in (ended.get("entity_ids") or []) if str(e).strip()}
            for st in hass.states.async_all():
                dom = st.entity_id.split(".", 1)[0]
                if dom in ("light", "climate") and st.state not in ("off", "unavailable", "unknown"):
                    if ent_allow and st.entity_id.lower() not in ent_allow:
                        continue
                    ea = (_resolve_entity_area_id(hass, st.entity_id) or "").strip().lower()
                    if ea and ea in area_set:
                        await hass.services.async_call(dom, "turn_off", {"entity_id": st.entity_id}, blocking=False)
        return 200, {"ok": True, "message": "Checked out — pass ended"}
    if action == "service":
        dom = str(payload.get("domain") or "")
        svc = str(payload.get("service") or "")
        eid = str(payload.get("entity_id") or "")
        raw_data = payload.get("data") if isinstance(payload.get("data"), dict) else {}
        ent_area = _resolve_entity_area_id(hass, eid)
        st_obj = hass.states.get(eid)
        device_class = (dict(getattr(st_obj, "attributes", {}) or {}).get("device_class")) if st_obj is not None else None
        ok, safe_data, reason = authorize_magic_pass_action(
            rec,
            dom,
            svc,
            eid,
            raw_data,
            ent_area,
            entity_device_class=str(device_class) if device_class is not None else None,
        )
        if not ok:
            return 403, {"error": reason}
        await hass.services.async_call(dom, svc, safe_data, blocking=False)
        return 200, {"ok": True, "message": "Updated"}
    return 400, {"error": "Unsupported action"}


def _security_headers(*, csp_nonce: str | None = None) -> dict[str, str]:
    if csp_nonce:
        csp = (
            f"default-src 'none'; style-src 'nonce-{csp_nonce}'; script-src 'nonce-{csp_nonce}'; "
            "connect-src 'self'; img-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'"
        )
    else:
        csp = "default-src 'none'; frame-ancestors 'none'; base-uri 'none'"
    return {
        "Content-Security-Policy": csp,
        "Referrer-Policy": "no-referrer",
        "X-Content-Type-Options": "nosniff",
        "Cache-Control": "no-store",
    }


class MagicPassPortalView(HomeAssistantView):
    """Bootstrap endpoint exchanging a Magic Pass link token for an HttpOnly SameSite=Strict cookie."""

    requires_auth = False
    url = "/api/house_control/pass/{token}"
    name = "api:house_control:magic_pass_portal"

    async def get(self, request: Any, token: str) -> Any:
        from aiohttp import web

        hass = request.app["hass"]
        runtime = hass.data.get(DOMAIN)
        if not runtime:
            return web.Response(text="House Control unavailable", status=503, headers=_security_headers())
        store = _session_store(runtime)
        if not store.allow_request(str(getattr(request, "remote", "") or "")):
            return web.Response(text="Too many requests", status=429, headers=_security_headers())
        if token == "portal":
            return await MagicPassPortalSessionView().get(request)
        state = runtime["state"]
        rec, err = verify_magic_pass(str(state.data.get("magic_pass_secret_hex") or ""), state.data.get("magic_passes") or {}, token)
        if rec is None:
            return web.Response(text=f"<!doctype html><html><body><h3>Pass unavailable</h3><p>{err}</p></body></html>", content_type="text/html", status=403, headers=_security_headers())
        sid, _csrf = store.create_session(rec["pass_id"], token, int(rec["expires_at_ms"]))
        resp = web.HTTPSeeOther("/api/house_control/pass/portal", headers=_security_headers())
        resp.set_cookie(
            PASS_SESSION_COOKIE,
            sid,
            httponly=True,
            samesite="Strict",
            secure=_is_https_request(request),
            path="/api/house_control/pass",
        )
        return resp


class MagicPassPortalSessionView(HomeAssistantView):
    """Cookie-authenticated Magic Pass HTML portal served with a per-response CSP nonce."""

    requires_auth = False
    url = "/api/house_control/pass/portal"
    name = "api:house_control:magic_pass_portal_session"

    async def get(self, request: Any) -> Any:
        from aiohttp import web

        hass = request.app["hass"]
        runtime = hass.data.get(DOMAIN)
        if not runtime:
            return web.Response(text="House Control unavailable", status=503, headers=_security_headers())
        store = _session_store(runtime)
        if not store.allow_request(str(getattr(request, "remote", "") or "")):
            return web.Response(text="Too many requests", status=429, headers=_security_headers())
        sid = str(request.cookies.get(PASS_SESSION_COOKIE) or "")
        sess = store.get_session(sid)
        if sess is None:
            return web.Response(text="<!doctype html><html><body><h3>Pass session required</h3></body></html>", content_type="text/html", status=403, headers=_security_headers())
        state = runtime["state"]
        rec, err = verify_magic_pass(str(state.data.get("magic_pass_secret_hex") or ""), state.data.get("magic_passes") or {}, sess["token"])
        if rec is None:
            store.drop_session(sid)
            return web.Response(text=f"<!doctype html><html><body><h3>Pass unavailable</h3><p>{err}</p></body></html>", content_type="text/html", status=403, headers=_security_headers())
        area_set = {str(a).strip().lower() for a in (rec.get("area_ids") or [])}
        ent_allow = {str(e).strip().lower() for e in (rec.get("entity_ids") or [])}
        scoped: list[dict[str, Any]] = []
        for st in hass.states.async_all():
            dom = st.entity_id.split(".", 1)[0]
            if dom not in ALLOWED_MAGIC_PASS_DOMAINS:
                continue
            attrs = dict(getattr(st, "attributes", {}) or {})
            if dom == "cover" and is_blocked_magic_pass_cover(st.entity_id, attrs.get("device_class")):
                continue
            ea = (_resolve_entity_area_id(hass, st.entity_id) or "").strip().lower()
            if ea not in area_set:
                continue
            if ent_allow and st.entity_id.lower() not in ent_allow:
                continue
            scoped.append({
                "entity_id": st.entity_id,
                "name": attrs.get("friendly_name") or st.entity_id,
                "state": st.state,
                "temperature": attrs.get("temperature"),
                "device_class": attrs.get("device_class"),
            })
        home_name = str((state.data.get("shared_config") or {}).get("home_name") or "House Control")
        csp_nonce = secrets.token_urlsafe(18)
        html_body = render_magic_pass_html(rec, scoped, "", home_name, csrf_token=sess["csrf_token"], csp_nonce=csp_nonce)
        return web.Response(text=html_body, content_type="text/html", headers=_security_headers(csp_nonce=csp_nonce))


class MagicPassCookieActionView(HomeAssistantView):
    """Cookie + CSRF + same-origin JSON action endpoint for Magic Passes (no tokens in URL)."""

    requires_auth = False
    url = "/api/house_control/pass/action"
    name = "api:house_control:magic_pass_action"

    async def post(self, request: Any) -> Any:
        import json
        from aiohttp import web

        hass = request.app["hass"]
        runtime = hass.data.get(DOMAIN)
        if not runtime:
            return web.json_response({"error": "not_loaded"}, status=503, headers=_security_headers())
        store = _session_store(runtime)
        if not store.allow_request(str(getattr(request, "remote", "") or "")):
            return web.json_response({"error": "rate_limited"}, status=429, headers=_security_headers())
        if not _is_same_origin(request):
            return web.json_response({"error": "cross_origin_denied"}, status=403, headers=_security_headers())
        sid = str(request.cookies.get(PASS_SESSION_COOKIE) or "")
        sess = store.get_session(sid)
        if sess is None:
            return web.json_response({"error": "session_required"}, status=403, headers=_security_headers())
        if not store.verify_csrf(sess, str(request.headers.get("X-HC-CSRF", "") or "")):
            return web.json_response({"error": "invalid_csrf"}, status=403, headers=_security_headers())
        raw_body = await request.read()
        if len(raw_body) > MAX_PASS_ACTION_BODY_BYTES:
            return web.json_response({"error": "payload_too_large"}, status=413, headers=_security_headers())
        try:
            body = json.loads(raw_body.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            return web.json_response({"error": "invalid_json"}, status=400, headers=_security_headers())
        if not isinstance(body, dict):
            return web.json_response({"error": "invalid_json"}, status=400, headers=_security_headers())
        code, resp = await process_magic_pass_action(hass, sess["token"], body)
        out = web.json_response(resp, status=code, headers=_security_headers())
        if code == 200 and str(body.get("action") or "").strip().lower() == "checkout":
            store.drop_session(sid)
            out.del_cookie(PASS_SESSION_COOKIE, path="/api/house_control/pass")
        return out


MagicPassActionView = MagicPassCookieActionView
