"""Clean-room whole-home BLE presence fusion, carry arbitration, and audio handoff rules."""

from __future__ import annotations

import math
import re
from statistics import median
from typing import Any

BLE_TX_PRESET_DBM: dict[str, float] = {
    "ultralow": -81.0,
    "ultra_low": -81.0,
    "low": -75.0,
    "medium": -67.0,
    "high": -59.0,
}

CARRY_PRIORITY_RANK: dict[str, int] = {
    "unplugged_wearable": 500,
    "unplugged_phone": 400,
    "unplugged_handheld": 300,
    "ble_tag": 200,
    "docked_or_charging": 100,
}

OCCUPANCY_MODES = frozenset({"weighted", "any_or", "ble_only", "ble_and_sensor", "sensor_only"})
SENSOR_OCCUPANCY_CLASSES = frozenset({"occupancy", "presence", "motion", "moving", "door", "opening"})
DEFAULT_REF_TX_DBM = -59.0
DEFAULT_CROSS_FLOOR_PENALTY_DB = 6.0
DEFAULT_DECAY_DB_PER_SEC = 1.5
DEFAULT_DECAY_GRACE_SEC = 2.0
DEFAULT_STALE_SEC = 12.0
DEFAULT_AREA_HOLD_SEC = 4.0
DEFAULT_OVERRIDE_MARGIN_DB = 8.0
DEFAULT_MAX_VELOCITY_DB_PER_SEC = 14.0
MAX_SPOTS_PER_AREA = 6
_IRK_RE = re.compile(r"^(?:irk:)?([0-9a-fA-F]{32})$")


def normalize_irk(raw: str | None) -> str | None:
    if not raw:
        return None
    txt = raw.strip()
    if txt.lower().startswith("irk:"):
        txt = txt[4:]
    cleaned = txt.replace("-", "").replace(":", "")
    m = _IRK_RE.match(cleaned)
    return m.group(1).lower() if m else None


def reference_tx_power_dbm(tx_power_preset: str | None, measured_power: float | None = None) -> float:
    if measured_power is not None and math.isfinite(measured_power) and -105.0 <= measured_power <= -20.0:
        return float(measured_power)
    key = str(tx_power_preset or "").strip().lower().replace(" ", "_")
    return BLE_TX_PRESET_DBM.get(key, DEFAULT_REF_TX_DBM)


def classify_ble_advertisement(
    *,
    source_entity_id: str = "",
    irk: str | None = None,
    manufacturer_id: int | None = None,
    payload_type: int | None = None,
    service_uuid: str | None = None,
    frame_type: int | None = None,
    tx_power_preset: str | None = None,
    measured_power: float | None = None,
    known_irks: set[str] | None = None,
) -> dict[str, Any]:
    """Classify BLE source and reject unanchored rolling Find My / FMDN cloud EID beacons."""
    norm_irk = normalize_irk(irk)
    eid_low = source_entity_id.strip().lower()
    if norm_irk and (known_irks is None or norm_irk in known_irks or eid_low.startswith("device_tracker.")):
        return {
            "kind": "private_ble_irk",
            "accepted": True,
            "normalized_id": f"irk:{norm_irk}",
            "ref_tx_dbm": reference_tx_power_dbm(tx_power_preset, measured_power),
            "rpa_rotation_ms": 0,
            "reason": "Private BLE IRK (0 ms RPA rotation)",
        }

    # Filter unanchored Apple Find My (0x004C type 0x12) and Google FMDN EID (0xFEAA frame 0x40)
    if manufacturer_id == 0x004C and payload_type == 0x12:
        return {
            "kind": "filtered_cloud_findmy",
            "accepted": False,
            "normalized_id": "",
            "ref_tx_dbm": DEFAULT_REF_TX_DBM,
            "rpa_rotation_ms": 0,
            "reason": "Filtered rolling Apple Find My advertisement without registered IRK",
        }
    uuid_norm = str(service_uuid or "").strip().lower().removeprefix("0x").lstrip("0")
    if uuid_norm == "feaa" and frame_type == 0x40:
        return {
            "kind": "filtered_cloud_fmdn",
            "accepted": False,
            "normalized_id": "",
            "ref_tx_dbm": DEFAULT_REF_TX_DBM,
            "rpa_rotation_ms": 0,
            "reason": "Filtered rolling Google FMDN EID advertisement without registered IRK",
        }

    if "ble_transmitter" in eid_low:
        return {
            "kind": "ha_companion_transmitter",
            "accepted": True,
            "normalized_id": eid_low,
            "ref_tx_dbm": reference_tx_power_dbm(tx_power_preset, measured_power),
            "rpa_rotation_ms": 0,
            "reason": "HA Companion BLE transmitter with preset TX compensation",
        }

    return {
        "kind": "static_beacon",
        "accepted": True,
        "normalized_id": eid_low or "beacon",
        "ref_tx_dbm": reference_tx_power_dbm(tx_power_preset, measured_power),
        "rpa_rotation_ms": 0,
        "reason": "Explicit BLE beacon",
    }


def step_scanner_reading(
    prev: dict[str, Any] | None,
    raw_rssi: float,
    now_ms: int,
    *,
    antenna_trim_db: float = 0.0,
    ref_tx_dbm: float = DEFAULT_REF_TX_DBM,
    max_velocity_db_per_sec: float = DEFAULT_MAX_VELOCITY_DB_PER_SEC,
) -> dict[str, Any]:
    """Update per-scanner 3-sample median + velocity-gated 1D Kalman RSSI estimate."""
    clamped = max(-110.0, min(-20.0, float(raw_rssi)))
    trim = max(-25.0, min(25.0, float(antenna_trim_db)))
    normalized = clamped + trim + (DEFAULT_REF_TX_DBM - float(ref_tx_dbm))
    window = list((prev or {}).get("window") or [])[-2:] + [normalized]
    med = float(median(window))

    prev_est = (prev or {}).get("kalman_dbm")
    prev_p = float((prev or {}).get("err_cov", 4.0))
    prev_ms = int((prev or {}).get("last_seen_ms", 0))

    if prev_est is None or prev_ms <= 0 or now_ms <= prev_ms:
        return {
            "window": window,
            "kalman_dbm": round(med, 2),
            "err_cov": 2.0,
            "last_seen_ms": int(now_ms),
            "packet_count": int((prev or {}).get("packet_count", 0)) + 1,
        }

    dt_sec = max(0.05, (now_ms - prev_ms) / 1000.0)
    max_step = max(2.0, max_velocity_db_per_sec * dt_sec)
    target = max(float(prev_est) - max_step, min(float(prev_est) + max_step, med))

    q = 0.08 * dt_sec
    r = 6.0
    p_pred = prev_p + q
    gain = p_pred / (p_pred + r)
    next_est = float(prev_est) + gain * (target - float(prev_est))
    next_p = (1.0 - gain) * p_pred
    return {
        "window": window,
        "kalman_dbm": round(next_est, 2),
        "err_cov": round(next_p, 4),
        "last_seen_ms": int(now_ms),
        "packet_count": int((prev or {}).get("packet_count", 0)) + 1,
    }


def effective_scanner_dbm(
    state: dict[str, Any] | None,
    now_ms: int,
    *,
    cross_floor: bool = False,
    cross_floor_penalty_db: float = DEFAULT_CROSS_FLOOR_PENALTY_DB,
    decay_grace_sec: float = DEFAULT_DECAY_GRACE_SEC,
    decay_db_per_sec: float = DEFAULT_DECAY_DB_PER_SEC,
    stale_sec: float = DEFAULT_STALE_SEC,
) -> float | None:
    if not state:
        return None
    last_ms = int(state.get("last_seen_ms") or 0)
    est = state.get("kalman_dbm")
    if last_ms <= 0 or est is None:
        return None
    age_sec = max(0.0, (now_ms - last_ms) / 1000.0)
    if age_sec > stale_sec:
        return None
    decayed = float(est) - max(0.0, age_sec - decay_grace_sec) * decay_db_per_sec
    if cross_floor:
        decayed -= max(0.0, float(cross_floor_penalty_db))
    return round(decayed, 2)


def score_area_signatures(
    live_by_scanner: dict[str, float],
    spots: list[dict[str, float]],
    scanner_floors: dict[str, int] | None = None,
    area_floor: int | None = None,
    cross_floor_penalty_db: float = DEFAULT_CROSS_FLOOR_PENALTY_DB,
    area_id: str | None = None,
    scanner_areas: dict[str, str] | None = None,
) -> float | None:
    """Score multi-spot Area signatures (up to 6 standing spots) in effective dBm."""
    if not live_by_scanner:
        return None
    if not spots:
        # Uncalibrated fallback: prefer scanners assigned to this area (penalize scanners in other areas).
        best = None
        for sid, dbm in live_by_scanner.items():
            adj = dbm
            if area_id and scanner_areas and sid in scanner_areas and scanner_areas[sid]:
                if scanner_areas[sid] != area_id:
                    adj -= max(cross_floor_penalty_db, 10.0)
            if area_floor is not None and scanner_floors and sid in scanner_floors and scanner_floors[sid] != area_floor:
                adj -= cross_floor_penalty_db
            if best is None or adj > best:
                best = adj
        return best

    best_score = None
    for spot in spots[:MAX_SPOTS_PER_AREA]:
        if not spot:
            continue
        diffs = []
        matched = 0
        for sid, target_dbm in spot.items():
            live = live_by_scanner.get(sid)
            if live is None:
                diffs.append(18.0)
            else:
                matched += 1
                diffs.append(abs(live - float(target_dbm)))
        if matched == 0:
            continue
        avg_diff = sum(diffs) / len(diffs)
        # Convert small profile distance to comparable dBm strength centered around -52 dBm
        score = -52.0 - avg_diff
        if best_score is None or score > best_score:
            best_score = score
    return round(best_score, 2) if best_score is not None else None


def select_area_with_hysteresis(
    prev_area_id: str | None,
    prev_switched_ms: int,
    candidate_scores: dict[str, float],
    packet_counts: dict[str, int],
    now_ms: int,
    *,
    hold_sec: float = DEFAULT_AREA_HOLD_SEC,
    override_margin_db: float = DEFAULT_OVERRIDE_MARGIN_DB,
) -> tuple[str | None, int, bool]:
    """Select winning area applying 4.0s dwell hysteresis unless beaten by >= 8.0 dB & >= 2 packets."""
    if not candidate_scores:
        return None, 0, False
    best_area, best_score = max(candidate_scores.items(), key=lambda kv: kv[1])
    if prev_area_id is None or prev_area_id not in candidate_scores:
        return best_area, int(now_ms), True
    if best_area == prev_area_id:
        return prev_area_id, prev_switched_ms or int(now_ms), False

    prev_score = candidate_scores[prev_area_id]
    margin = best_score - prev_score
    held_sec = max(0.0, (now_ms - prev_switched_ms) / 1000.0) if prev_switched_ms > 0 else hold_sec
    new_pkts = int(packet_counts.get(best_area, 0))
    if margin >= override_margin_db and new_pkts >= 2:
        return best_area, int(now_ms), True
    if held_sec >= hold_sec and margin >= 1.5:
        return best_area, int(now_ms), True
    return prev_area_id, prev_switched_ms or int(now_ms), False


def evaluate_area_occupancy(
    area_id: str,
    *,
    mode: str = "weighted",
    threshold_pct: int = 50,
    ble_confidence_pct: int = 0,
    binary_sensors: list[dict[str, Any]] | None = None,
    own_entity_ids: set[str] | None = None,
) -> dict[str, Any]:
    """Fuse BLE proximity confidence with area sensors while blocking self-feedback entities."""
    clean_mode = mode if mode in OCCUPANCY_MODES else "weighted"
    thresh = max(20, min(95, int(threshold_pct))) / 100.0
    ble_score = max(0.0, min(1.0, float(ble_confidence_pct) / 100.0))

    own = {e.lower() for e in (own_entity_ids or set())}
    filtered_sensors = []
    for s in (binary_sensors or []):
        eid = str(s.get("entity_id") or "").strip().lower()
        if not eid:
            continue
        if eid in own or eid.startswith("binary_sensor.house_control_"):
            continue
        dc = str(s.get("device_class") or "").strip().lower()
        if dc and dc not in SENSOR_OCCUPANCY_CLASSES:
            continue
        filtered_sensors.append(s)

    sensor_on = any(str(s.get("state") or "").strip().lower() == "on" for s in filtered_sensors)
    sensor_score = 1.0 if sensor_on else 0.0

    if clean_mode == "ble_only":
        fused = ble_score
        occupied = fused >= thresh
    elif clean_mode == "sensor_only":
        fused = sensor_score
        occupied = sensor_on
    elif clean_mode == "any_or":
        fused = max(ble_score, sensor_score)
        occupied = (ble_score >= thresh) or sensor_on
    elif clean_mode == "ble_and_sensor":
        # Fail closed: requires BOTH BLE confidence above threshold AND active binary sensor
        fused = min(ble_score, sensor_score) if filtered_sensors else 0.0
        occupied = (ble_score >= thresh) and sensor_on
    else:
        # Weighted fusion: active sensor carries 0.65, BLE confidence carries 0.55 (clamped to 1.0)
        if not filtered_sensors:
            fused = ble_score
        elif ble_score <= 0.0:
            fused = sensor_score * 0.75
        else:
            fused = min(1.0, (0.55 * ble_score) + (0.65 * sensor_score))
        occupied = fused >= thresh

    return {
        "area_id": area_id,
        "occupied": bool(occupied),
        "mode": clean_mode,
        "confidence_pct": int(round(max(0.0, min(1.0, fused)) * 100)),
        "ble_score": round(ble_score, 3),
        "sensor_score": round(sensor_score, 3),
        "sensor_count": len(filtered_sensors),
    }


def arbitrate_person_devices(candidates: list[dict[str, Any]]) -> dict[str, Any] | None:
    """Select the carried device for a person using deterministic carry-priority ranking."""
    valid = [c for c in candidates if c.get("area_id")]
    if not valid:
        return None

    def _key(item: dict[str, Any]) -> tuple[int, int, int]:
        kind = str(item.get("device_kind") or "ble_tag").lower()
        if bool(item.get("is_charging")) or bool(item.get("is_docked")):
            rank = CARRY_PRIORITY_RANK["docked_or_charging"]
        else:
            rank = CARRY_PRIORITY_RANK.get(kind, CARRY_PRIORITY_RANK["ble_tag"])
        conf = int(item.get("confidence_pct") or 0)
        ts = int(item.get("last_updated_ms") or 0)
        return (rank, conf, ts)

    best = max(valid, key=_key)
    out = dict(best)
    out["carry_priority"] = _key(best)[0]
    return out


def resolve_smart_targets(
    people_state: dict[str, dict[str, Any]],
    areas_state: dict[str, dict[str, Any]],
    speakers_by_area: dict[str, list[str]],
    *,
    target_people: list[str] | None = None,
    use_occupied_areas: bool = False,
    muted_areas: set[str] | None = None,
) -> dict[str, Any]:
    """Resolve `occupied_areas` and `person.<id>` smart speaker targets cleanly."""
    muted = muted_areas or set()
    chosen_areas: list[str] = []
    if use_occupied_areas:
        for aid, st in sorted(areas_state.items()):
            if st.get("occupied") and aid not in muted and aid not in chosen_areas:
                chosen_areas.append(aid)

    person_areas: dict[str, str] = {}
    for pid in (target_people or []):
        pst = people_state.get(pid) or {}
        aid = pst.get("area_id")
        if aid and aid not in muted:
            person_areas[pid] = aid
            if aid not in chosen_areas:
                chosen_areas.append(aid)

    speakers: list[str] = []
    for aid in chosen_areas:
        for sp in speakers_by_area.get(aid, []):
            if sp not in speakers:
                speakers.append(sp)
    return {
        "area_ids": chosen_areas,
        "speaker_ids": speakers,
        "person_areas": person_areas,
    }


def evaluate_audio_handoff(
    *,
    enabled: bool,
    carried_area_id: str | None,
    dwell_started_ms: int,
    dwell_sec: int,
    now_ms: int,
    last_handoff_ms: int,
    cooldown_sec: int,
    active_source_player_id: str | None,
    active_source_area_id: str | None,
    target_player_id: str | None,
    target_area_occupied: bool = True,
    skip_unoccupied: bool = True,
    use_transfer_queue: bool = True,
) -> dict[str, Any]:
    """Evaluate whether active media should follow a carried person into `carried_area_id`."""
    clamped_dwell = max(3, min(60, int(dwell_sec)))
    if not enabled or not carried_area_id or not active_source_player_id or not target_player_id:
        return {"should_handoff": False, "reason": "unconfigured_or_inactive"}
    if active_source_player_id == target_player_id or carried_area_id == active_source_area_id:
        return {"should_handoff": False, "reason": "same_area_or_speaker"}
    if skip_unoccupied and not target_area_occupied:
        return {"should_handoff": False, "reason": "target_unoccupied"}
    if dwell_started_ms <= 0 or (now_ms - dwell_started_ms) < clamped_dwell * 1000:
        return {"should_handoff": False, "reason": "waiting_dwell"}
    if last_handoff_ms > 0 and (now_ms - last_handoff_ms) < max(15, cooldown_sec) * 1000:
        return {"should_handoff": False, "reason": "cooldown"}
    return {
        "should_handoff": True,
        "source_player_id": active_source_player_id,
        "target_player_id": target_player_id,
        "target_area_id": carried_area_id,
        "service": "music_assistant.transfer_queue" if use_transfer_queue else "media_player.handoff",
    }


def normalize_presence_config(raw: Any) -> dict[str, Any]:
    """Validate and bound whole-home BLE occupancy fusion, scanners, and carry-priority devices."""
    src = raw if isinstance(raw, dict) else {}
    areas_out: list[dict[str, Any]] = []
    for a in (src.get("areas") or [])[:64]:
        if not isinstance(a, dict):
            continue
        aid = str(a.get("area_id") or a.get("areaId") or "").strip()[:80]
        if not aid:
            continue
        spots_out: list[dict[str, float]] = []
        for sp in (a.get("spots") or [])[:MAX_SPOTS_PER_AREA]:
            if not isinstance(sp, dict):
                continue
            clean_sp: dict[str, float] = {}
            for sk, sv in list(sp.items())[:24]:
                try:
                    clean_sp[str(sk).strip()[:80]] = max(-110.0, min(-20.0, float(sv)))
                except (TypeError, ValueError):
                    continue
            if clean_sp:
                spots_out.append(clean_sp)
        mode_raw = str(a.get("mode") or "weighted").strip().lower()
        areas_out.append(
            {
                "area_id": aid,
                "area_name": str(a.get("area_name") or a.get("areaName") or aid).strip()[:80],
                "floor": a.get("floor") if isinstance(a.get("floor"), int) else None,
                "mode": mode_raw if mode_raw in OCCUPANCY_MODES else "weighted",
                "threshold_pct": max(20, min(95, int(a.get("threshold_pct") or a.get("thresholdPct") or 50))),
                "sensor_entity_ids": [str(s).strip()[:120] for s in (a.get("sensor_entity_ids") or a.get("sensorEntityIds") or []) if str(s).strip()][:24],
                "spots": spots_out,
            }
        )

    devices_out: list[dict[str, Any]] = []
    for d in (src.get("devices") or [])[:64]:
        if not isinstance(d, dict):
            continue
        did = str(d.get("device_id") or d.get("deviceId") or d.get("ble_id") or "").strip().lower()[:120]
        pid = str(d.get("person_id") or d.get("personId") or "").strip()[:80]
        if not did or not pid:
            continue
        kind = str(d.get("device_kind") or d.get("deviceKind") or "unplugged_phone").strip().lower()
        if kind not in CARRY_PRIORITY_RANK:
            kind = "ble_tag"
        devices_out.append(
            {
                "device_id": did,
                "person_id": pid,
                "person_name": str(d.get("person_name") or d.get("personName") or pid).strip()[:80],
                "device_kind": kind,
                "irk": normalize_irk(d.get("irk")) or "",
                "tx_power_preset": str(d.get("tx_power_preset") or d.get("txPowerPreset") or "").strip().lower(),
                "charging_entity_id": str(d.get("charging_entity_id") or d.get("chargingEntityId") or "").strip()[:120],
            }
        )

    scanners_out: dict[str, dict[str, Any]] = {}
    raw_scanners = src.get("scanners") if isinstance(src.get("scanners"), dict) else {}
    for sk, sv in list(raw_scanners.items())[:64]:
        sid = str(sk).strip()[:80]
        if not sid or not isinstance(sv, dict):
            continue
        scanners_out[sid] = {
            "area_id": str(sv.get("area_id") or sv.get("areaId") or "").strip()[:80],
            "floor": sv.get("floor") if isinstance(sv.get("floor"), int) else None,
            "antenna_trim_db": round(max(-25.0, min(25.0, float(sv.get("antenna_trim_db") or sv.get("antennaTrimDb") or 0.0))), 1),
        }

    return {
        "areas": areas_out,
        "devices": devices_out,
        "scanners": scanners_out,
        "cross_floor_penalty_db": round(max(0.0, min(20.0, float(src.get("cross_floor_penalty_db", DEFAULT_CROSS_FLOOR_PENALTY_DB)))), 1),
    }


def run_presence_fusion(
    cfg: dict[str, Any],
    runtime_in: dict[str, Any],
    sightings: list[dict[str, Any]],
    ha_states: dict[str, dict[str, Any]],
    own_entity_ids: set[str],
    now_ms: int,
) -> tuple[dict[str, Any], dict[str, Any], list[dict[str, Any]]]:
    """Process BLE scanner sightings, arbitrate person devices, and fuse area occupancy."""
    rt = dict(runtime_in or {})
    scanners_cfg = cfg.get("scanners") or {}
    scanner_floors = {sid: sc.get("floor") for sid, sc in scanners_cfg.items() if sc.get("floor") is not None}
    scanner_areas = {sid: str(sc.get("area_id") or "") for sid, sc in scanners_cfg.items()}
    cross_penalty = float(cfg.get("cross_floor_penalty_db", DEFAULT_CROSS_FLOOR_PENALTY_DB))

    dev_cfg_by_id: dict[str, dict[str, Any]] = {}
    dev_cfg_by_irk: dict[str, dict[str, Any]] = {}
    known_irks: set[str] = set()
    for d in cfg.get("devices") or []:
        did = str(d.get("device_id") or "").lower()
        if did:
            dev_cfg_by_id[did] = d
        irk = str(d.get("irk") or "").lower()
        if irk:
            known_irks.add(irk)
            dev_cfg_by_irk[irk] = d

    scanner_filters: dict[str, dict[str, Any]] = dict(rt.get("scanner_filters") or {})
    filtered_events: list[dict[str, Any]] = []
    for s in sightings:
        if not isinstance(s, dict):
            continue
        ad = classify_ble_advertisement(
            source_entity_id=str(s.get("device_id") or s.get("source_entity_id") or ""),
            irk=s.get("irk"),
            manufacturer_id=s.get("manufacturer_id"),
            payload_type=s.get("payload_type"),
            service_uuid=s.get("service_uuid"),
            frame_type=s.get("frame_type"),
            tx_power_preset=s.get("tx_power_preset"),
            measured_power=s.get("measured_power"),
            known_irks=known_irks or None,
        )
        if not ad["accepted"]:
            filtered_events.append(ad)
            continue

        norm_irk = normalize_irk(s.get("irk"))
        raw_did = str(s.get("device_id") or s.get("source_entity_id") or "").strip().lower()
        dev = (norm_irk and dev_cfg_by_irk.get(norm_irk)) or dev_cfg_by_id.get(raw_did) or {"device_id": ad["normalized_id"]}
        canonical_did = str(dev.get("device_id") or ad["normalized_id"])
        scanner_id = str(s.get("scanner_id") or "").strip()
        if not scanner_id:
            continue
        trim = float((scanners_cfg.get(scanner_id) or {}).get("antenna_trim_db") or 0.0)
        ref_tx = reference_tx_power_dbm(dev.get("tx_power_preset") or s.get("tx_power_preset"), s.get("measured_power"))
        per_dev = dict(scanner_filters.get(canonical_did) or {})
        per_dev[scanner_id] = step_scanner_reading(
            per_dev.get(scanner_id),
            float(s.get("rssi", -95.0)),
            int(s.get("timestamp_ms") or now_ms),
            antenna_trim_db=trim,
            ref_tx_dbm=ref_tx,
        )
        scanner_filters[canonical_did] = per_dev

    areas_cfg = cfg.get("areas") or []
    area_name_map = {a["area_id"]: a.get("area_name") or a["area_id"] for a in areas_cfg}
    area_hist: dict[str, dict[str, Any]] = dict(rt.get("device_areas") or {})

    # 1. Determine current best Area for every tracked device via multi-spot & hysteresis
    per_person_candidates: dict[str, list[dict[str, Any]]] = {}
    for d in cfg.get("devices") or []:
        did = str(d.get("device_id") or "")
        pid = str(d.get("person_id") or "")
        if not did or not pid:
            continue
        per_dev = scanner_filters.get(did) or {}
        live_dbm: dict[str, float] = {}
        pkts_by_scanner: dict[str, int] = {}
        for sid, st in per_dev.items():
            eff = effective_scanner_dbm(st, now_ms)
            if eff is not None:
                live_dbm[sid] = eff
                pkts_by_scanner[sid] = int(st.get("packet_count") or 0)
        if not live_dbm:
            continue

        scores: dict[str, float] = {}
        for a in areas_cfg:
            aid = a["area_id"]
            sc = score_area_signatures(
                live_dbm,
                a.get("spots") or [],
                scanner_floors=scanner_floors,
                area_floor=a.get("floor"),
                cross_floor_penalty_db=cross_penalty,
                area_id=aid,
                scanner_areas=scanner_areas,
            )
            if sc is not None:
                scores[aid] = sc

        prev_rec = area_hist.get(did) or {}
        cand_streaks: dict[str, int] = dict(prev_rec.get("cand_streaks") or {})
        best_cand = max(scores.items(), key=lambda kv: kv[1])[0] if scores else None
        next_streaks: dict[str, int] = {}
        if best_cand:
            next_streaks[best_cand] = int(cand_streaks.get(best_cand, 0)) + 1
        won_area, won_ms, _ = select_area_with_hysteresis(
            prev_rec.get("area_id"),
            int(prev_rec.get("switched_at_ms") or 0),
            scores,
            next_streaks,
            now_ms,
        )
        if not won_area:
            continue
        area_hist[did] = {"area_id": won_area, "switched_at_ms": won_ms, "cand_streaks": {} if won_area == best_cand else next_streaks}

        best_dbm = scores[won_area]
        conf_pct = max(25, min(99, int(round(((best_dbm + 95.0) / 55.0) * 100.0))))
        ch_eid = str(d.get("charging_entity_id") or "")
        is_charging = bool(ch_eid and str((ha_states.get(ch_eid) or {}).get("state") or "").lower() in ("on", "true", "charging", "full"))
        per_person_candidates.setdefault(pid, []).append(
            {
                "device_id": did,
                "person_id": pid,
                "person_name": d.get("person_name") or pid,
                "device_kind": d.get("device_kind") or "ble_tag",
                "is_charging": is_charging,
                "area_id": won_area,
                "area_name": area_name_map.get(won_area, won_area),
                "confidence_pct": conf_pct,
                "last_updated_ms": now_ms,
            }
        )

    # 2. Arbitrate carried device per person
    people_state: dict[str, Any] = {}
    ble_area_conf: dict[str, int] = {}
    occupants_by_area: dict[str, list[str]] = {}
    for pid, cands in per_person_candidates.items():
        win = arbitrate_person_devices(cands)
        if not win:
            continue
        people_state[pid] = {
            "person_id": pid,
            "person_name": win["person_name"],
            "area_id": win["area_id"],
            "area_name": win["area_name"],
            "carried_device": win["device_id"],
            "carry_kind": win["device_kind"],
            "carry_priority": win["carry_priority"],
            "confidence_pct": win["confidence_pct"],
        }
        aid = win["area_id"]
        ble_area_conf[aid] = max(ble_area_conf.get(aid, 0), int(win["confidence_pct"]))
        occupants_by_area.setdefault(aid, []).append(win["person_name"])

    # 3. Evaluate weighted occupancy per Area (filtering out self-feedback binary_sensors)
    areas_state: dict[str, Any] = {}
    for a in areas_cfg:
        aid = a["area_id"]
        sensor_snapshots = []
        for eid in a.get("sensor_entity_ids") or []:
            st = ha_states.get(eid) or {}
            attrs = st.get("attributes") or {}
            sensor_snapshots.append(
                {
                    "entity_id": eid,
                    "state": st.get("state", "off"),
                    "device_class": attrs.get("device_class", ""),
                }
            )
        occ = evaluate_area_occupancy(
            aid,
            mode=a.get("mode", "weighted"),
            threshold_pct=int(a.get("threshold_pct", 50)),
            ble_confidence_pct=ble_area_conf.get(aid, 0),
            binary_sensors=sensor_snapshots,
            own_entity_ids=own_entity_ids,
        )
        occ["area_name"] = a.get("area_name") or aid
        occ["occupants"] = sorted(occupants_by_area.get(aid, []))
        occ["spot_count"] = len(a.get("spots") or [])
        areas_state[aid] = occ

    next_rt = {"scanner_filters": scanner_filters, "device_areas": area_hist}
    next_state = {"areas": areas_state, "people": people_state, "updated_at_ms": int(now_ms)}
    return next_state, next_rt, filtered_events

