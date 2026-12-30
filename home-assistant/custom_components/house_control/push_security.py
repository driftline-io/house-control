"""Anti-SSRF UnifiedPush endpoint validation and AES-256-GCM E2E envelope encryption."""

from __future__ import annotations

import asyncio
import base64
import ipaddress
import json
import secrets
import socket
from typing import Any
from urllib.parse import urlparse

_RFC1918_NETWORKS = (
    ipaddress.ip_network("10.0.0.0/8"),
    ipaddress.ip_network("172.16.0.0/12"),
    ipaddress.ip_network("192.168.0.0/16"),
)
_CGNAT_NETWORK = ipaddress.ip_network("100.64.0.0/10")
_IPV6_ULA_NETWORK = ipaddress.ip_network("fc00::/7")
_IPV6_LINK_LOCAL = ipaddress.ip_network("fe80::/10")
_IPV4_LINK_LOCAL = ipaddress.ip_network("169.254.0.0/16")
_MAX_ENDPOINT_LEN = 1000


def _is_rfc1918_ipv4(addr: ipaddress.IPv4Address | ipaddress.IPv6Address) -> bool:
    return isinstance(addr, ipaddress.IPv4Address) and any(addr in net for net in _RFC1918_NETWORKS)


def _is_disallowed_ip(addr: ipaddress.IPv4Address | ipaddress.IPv6Address) -> bool:
    if isinstance(addr, ipaddress.IPv6Address) and addr.ipv4_mapped is not None:
        return _is_disallowed_ip(addr.ipv4_mapped)
    if (
        addr.is_loopback
        or addr.is_multicast
        or addr.is_unspecified
        or addr.is_link_local
        or addr.is_reserved
    ):
        return True
    if isinstance(addr, ipaddress.IPv4Address):
        if addr in _IPV4_LINK_LOCAL or addr in _CGNAT_NETWORK:
            return True
    else:
        if addr in _IPV6_LINK_LOCAL or addr in _IPV6_ULA_NETWORK:
            return True
    return False


def _parse_endpoint(raw_url: str) -> tuple[str, str, int] | None:
    url = (raw_url or "").strip()
    if not url or len(url) > _MAX_ENDPOINT_LEN:
        return None
    try:
        parsed = urlparse(url)
    except ValueError:
        return None
    if parsed.scheme not in ("https", "http"):
        return None
    if not parsed.hostname or parsed.username or parsed.password:
        return None
    host = parsed.hostname.lower().strip("[]")
    if not host or host == "localhost" or host.endswith(".localhost"):
        return None
    port = parsed.port or (443 if parsed.scheme == "https" else 80)
    return parsed.scheme, host, port


def is_safe_push_endpoint(raw_url: str) -> bool:
    """Validate UnifiedPush URL statically against credentials, SSRF IPs, and remote HTTP."""
    parsed = _parse_endpoint(raw_url)
    if parsed is None:
        return False
    scheme, host, _port = parsed
    try:
        addr = ipaddress.ip_address(host)
    except ValueError:
        if scheme == "https":
            return True
        return host.endswith(".local") or host.endswith(".lan")

    if _is_disallowed_ip(addr):
        return False
    if scheme == "http":
        return _is_rfc1918_ipv4(addr)
    return True


async def async_is_safe_push_endpoint(raw_url: str) -> bool:
    """Resolve DNS and verify every returned IP passes anti-SSRF rules (fail closed)."""
    if not is_safe_push_endpoint(raw_url):
        return False
    parsed = _parse_endpoint(raw_url)
    if parsed is None:
        return False
    scheme, host, port = parsed
    try:
        ipaddress.ip_address(host)
        return True
    except ValueError:
        pass
    try:
        loop = asyncio.get_running_loop()
        infos = await loop.getaddrinfo(host, port, type=socket.SOCK_STREAM)
    except OSError:
        return False
    if not infos:
        return False
    for info in infos:
        raw_ip = str(info[4][0]).split("%", 1)[0]
        try:
            addr = ipaddress.ip_address(raw_ip)
        except ValueError:
            return False
        if _is_disallowed_ip(addr):
            return False
        if scheme == "http" and not _is_rfc1918_ipv4(addr):
            return False
    return True


def encrypt_unified_push_envelope(
    payload: dict[str, Any],
    key_b64: str,
    ref: str | None = None,
) -> str:
    """Encrypt a push payload JSON into House Control's AES-256-GCM wire envelope."""
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM

    key = base64.b64decode(key_b64.strip(), validate=True)
    if len(key) != 32:
        raise ValueError("Push E2E key must decode to 32 bytes")
    nonce_ref = (ref or secrets.token_urlsafe(12)).strip()
    if not nonce_ref:
        raise ValueError("Envelope ref must be non-empty")
    iv = secrets.token_bytes(12)
    plaintext = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    ct = AESGCM(key).encrypt(iv, plaintext, nonce_ref.encode("utf-8"))
    return json.dumps(
        {
            "v": 1,
            "ref": nonce_ref,
            "enc": base64.b64encode(iv + ct).decode("ascii"),
        },
        separators=(",", ":"),
    )
