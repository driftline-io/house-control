"""Pure, read-only Grafana / Sentinel webhook normalizer and evidence builder."""

from __future__ import annotations

import hashlib
import hmac
import re
import time
from typing import Any

MAX_SENTINEL_INCIDENTS = 24
MAX_SENTINEL_ROWS = 12
SENTINEL_WEBHOOK_PATH = "/api/house_control/sentinel/grafana"

_JWT_OR_BEARER_RE = re.compile(
    r"\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+|\bBearer\s+\S+",
    re.IGNORECASE,
)
_USERINFO_URL_RE = re.compile(r"(https?://)[^/@\s]+:[^/@\s]+@", re.IGNORECASE)
_SECRET_KV_RE = re.compile(
    r"(token|password|secret|api_key|apikey|authsig)=[^\s&\"']+",
    re.IGNORECASE,
)


def redact_sentinel_text(raw: Any, max_len: int = 240) -> str:
    """Redact tokens, JWTs, credentials, and control chars from untrusted webhook text."""
    text = str(raw or "").replace("\r", " ").replace("\n", " ").strip()
    if not text:
        return ""
    text = _JWT_OR_BEARER_RE.sub("[redacted]", text)
    text = _USERINFO_URL_RE.sub(r"\1[redacted]@", text)
    text = _SECRET_KV_RE.sub(r"\1=[redacted]", text)
    return text[:max_len]


def hash_sentinel_secret(secret: str) -> str:
    clean = str(secret or "").strip()
    if not clean:
        return ""
    return hashlib.sha256(clean.encode("utf-8")).hexdigest()


def verify_sentinel_secret(presented: str, expected_sha256: str) -> bool:
    if not expected_sha256 or not presented:
        return False
    digest = hash_sentinel_secret(presented)
    if not digest:
        return False
    return hmac.compare_digest(digest, expected_sha256)


def _norm_severity(raw: Any) -> str:
    low = str(raw or "").strip().lower()
    if low in ("critical", "crit", "page", "p1", "high", "urgent"):
        return "critical"
    if low in ("info", "informational", "low"):
        return "info"
    return "warning"


def _correlate_ha_states(target: str, ha_states: dict[str, dict[str, Any]] | None) -> tuple[str, str]:
    """Strictly read-only correlation of target slug against existing HA state entities."""
    if not ha_states:
        return ("not_collected", "No Home Assistant runtime state snapshot available")
    slug = re.sub(r"[^a-z0-9]+", "_", target.lower()).strip("_")
    if len(slug) < 2:
        return ("unknown", "Alert did not identify a specific host/service for HA lookup")
    matches: list[str] = []
    for eid, st_obj in sorted(ha_states.items()):
        low_id = eid.lower()
        name = str((st_obj or {}).get("friendly_name") or "").lower()
        if slug in low_id or slug in name:
            st = redact_sentinel_text((st_obj or {}).get("state"), max_len=40)
            matches.append(f"{eid}={st}")
            if len(matches) >= 3:
                break
    if not matches:
        return ("unknown", f"No matching Home Assistant entity found for '{redact_sentinel_text(target, 48)}'")
    has_bad = any(("unavailable" in m or "problem" in m or "=on" in m and "problem" in m) for m in matches)
    return ("caution" if has_bad else "verified", "; ".join(matches))


def _row(label: str, value: str, status: str, source: str) -> dict[str, str]:
    clean_status = status if status in ("verified", "caution", "unknown", "recommended", "not_collected") else "unknown"
    return {
        "label": redact_sentinel_text(label, 64),
        "value": redact_sentinel_text(value, 220),
        "status": clean_status,
        "source": redact_sentinel_text(source, 48),
    }


def _normalize_single_alert(
    alert: dict[str, Any],
    top_status: str,
    ha_states: dict[str, dict[str, Any]] | None,
    ts_ms: int,
) -> dict[str, Any]:
    labels = alert.get("labels") if isinstance(alert.get("labels"), dict) else {}
    annotations = alert.get("annotations") if isinstance(alert.get("annotations"), dict) else {}
    values = alert.get("values") if isinstance(alert.get("values"), dict) else {}

    status_raw = str(alert.get("status") or top_status or "firing").strip().lower()
    status = "resolved" if status_raw == "resolved" else "firing"
    title = redact_sentinel_text(
        labels.get("alertname") or labels.get("alert") or annotations.get("summary") or "Homelab Alert",
        max_len=120,
    ) or "Homelab Alert"
    severity = _norm_severity(labels.get("severity"))
    target = redact_sentinel_text(
        labels.get("container")
        or labels.get("service")
        or labels.get("host")
        or labels.get("instance")
        or labels.get("job")
        or "",
        max_len=100,
    )
    fingerprint = redact_sentinel_text(alert.get("fingerprint"), max_len=64)
    if fingerprint:
        inc_id = f"gf:{fingerprint}"
    else:
        digest = hashlib.sha256(f"{title}|{target}".encode("utf-8")).hexdigest()[:16]
        inc_id = f"hc:{digest}"

    rows: list[dict[str, str]] = [
        _row("Alert", title, "verified", "Grafana"),
        _row("Status", status.upper(), "verified", "Grafana"),
        _row("Severity", severity.upper(), "verified", "Grafana labels"),
    ]
    if target:
        rows.append(_row("Target", target, "verified", "Grafana labels"))
    else:
        rows.append(_row("Target", "Not provided in alert labels", "unknown", "Grafana labels"))

    summary_note = redact_sentinel_text(annotations.get("summary") or annotations.get("description"), max_len=200)
    if summary_note:
        rows.append(_row("Summary", summary_note, "verified", "Grafana annotation"))
    if values:
        val_txt = ", ".join(f"{k}={v}" for k, v in list(values.items())[:4])
        rows.append(_row("Evaluation", val_txt, "verified", "Grafana metrics"))

    starts_at = redact_sentinel_text(alert.get("startsAt"), max_len=48)
    if starts_at:
        rows.append(_row("Started", starts_at, "verified", "Grafana"))

    if status == "firing":
        ha_status, ha_val = _correlate_ha_states(target or title, ha_states)
        rows.append(_row("HA correlation", ha_val, ha_status, "HA read-only states"))
        rows.append(
            _row(
                "Next check",
                "Inspect host/container logs or Grafana panel before restarting any service",
                "recommended",
                "Sentinel guide",
            )
        )
        summary = f"Firing · {title}" + (f" ({target})" if target else "")
        resolved_at_ms = None
    else:
        ends_at = redact_sentinel_text(alert.get("endsAt"), max_len=48)
        if ends_at:
            rows.append(_row("Ended", ends_at, "verified", "Grafana"))
        summary = f"Resolved · {title}" + (f" ({target})" if target else "")
        resolved_at_ms = ts_ms

    return {
        "id": inc_id,
        "title": title,
        "status": status,
        "severity": severity,
        "target": target,
        "summary": summary[:160],
        "updated_at_ms": ts_ms,
        "resolved_at_ms": resolved_at_ms,
        "acknowledged": False,
        "rows": rows[:MAX_SENTINEL_ROWS],
    }


def normalize_grafana_webhook(
    payload: Any,
    ha_states: dict[str, dict[str, Any]] | None = None,
    now_ms: int | None = None,
) -> list[dict[str, Any]]:
    """Parse Grafana Alerting webhook JSON into bounded read-only Sentinel incidents."""
    if not isinstance(payload, dict):
        raise ValueError("Grafana webhook payload must be a JSON object")
    ts_ms = now_ms if now_ms is not None else int(time.time() * 1000)
    top_status = str(payload.get("status") or "firing").strip().lower()
    raw_alerts = payload.get("alerts")
    alerts_list: list[dict[str, Any]]
    if isinstance(raw_alerts, list):
        alerts_list = [a for a in raw_alerts if isinstance(a, dict)][:MAX_SENTINEL_INCIDENTS]
        if not alerts_list:
            raise ValueError("Grafana webhook 'alerts' list contains no alert objects")
    else:
        alerts_list = [payload]

    return [_normalize_single_alert(a, top_status, ha_states, ts_ms) for a in alerts_list]


def build_synthetic_test_incident(now_ms: int | None = None) -> dict[str, Any]:
    """Safe synthetic test incident triggered by an admin from Settings."""
    ts_ms = now_ms if now_ms is not None else int(time.time() * 1000)
    return _normalize_single_alert(
        {
            "status": "firing",
            "fingerprint": "house_control_self_test",
            "labels": {
                "alertname": "Sentinel Test Alert",
                "severity": "info",
                "service": "house-control",
            },
            "annotations": {
                "summary": "Admin self-test alert confirming wall-panel delivery and read-only card rendering.",
            },
        },
        top_status="firing",
        ha_states=None,
        ts_ms=ts_ms,
    )


def upsert_sentinel_incidents(
    existing: list[dict[str, Any]],
    incoming: list[dict[str, Any]],
) -> list[dict[str, Any]]:
    """Merge incoming incidents cleanly: reset ack on re-fire, keep active alerts first, cap size."""
    by_id: dict[str, dict[str, Any]] = {}
    for item in existing:
        if isinstance(item, dict) and item.get("id"):
            by_id[str(item["id"])] = dict(item)

    for inc in incoming:
        inc_id = str(inc.get("id") or "")
        if not inc_id:
            continue
        prev = by_id.get(inc_id)
        merged = dict(inc)
        if inc["status"] == "resolved" and prev:
            # Resolved transition preserves existing investigation evidence rows and adds recovery details
            prev_rows = list(prev.get("rows") or [])
            extra = [r for r in inc.get("rows") or [] if r.get("label") in ("Status", "Ended")]
            merged["rows"] = (extra + [r for r in prev_rows if r.get("label") != "Status"])[:MAX_SENTINEL_ROWS]
            merged["acknowledged"] = False
        elif inc["status"] == "firing":
            # New or re-firing alert resets acknowledged flag so operator gets notified cleanly
            merged["acknowledged"] = False
            merged["resolved_at_ms"] = None
        by_id[inc_id] = merged

    ordered = sorted(
        by_id.values(),
        key=lambda x: (0 if x.get("status") == "firing" else 1, -int(x.get("updated_at_ms", 0))),
    )
    return ordered[:MAX_SENTINEL_INCIDENTS]
