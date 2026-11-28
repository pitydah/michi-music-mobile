#!/usr/bin/env python3
"""MIM04-11 real-network probe for Michi Whisker discovery.

Joins 224.0.0.167:53318 and records *real* multicast announcements. It never
sends unicast traffic and never treats loopback packets as LAN evidence.

Usage:
  python3 scripts/michi_interop_lab_probe.py --seconds 20
  python3 scripts/michi_interop_lab_probe.py --seconds 30 --expect-michi-id <id>
"""
from __future__ import annotations

import argparse
import json
import socket
import struct
import time
from statistics import mean

GROUP = "224.0.0.167"
PORT = 53318
SERVICES = {
    "michi-music-player", "michi-micro-server", "michi-mobile",
    "michi-stream-standard", "michi-stream-hifi",
}
ROLES = {
    "desktop_player", "library_master", "sync_host", "music_server",
    "library_host", "playback_host", "mobile_player", "remote_controller",
    "sync_client", "audio_receiver",
}


def percentile(values: list[float], p: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    index = (len(ordered) - 1) * p
    lower = int(index)
    upper = min(lower + 1, len(ordered) - 1)
    if lower == upper:
        return round(ordered[lower], 3)
    weight = index - lower
    return round(ordered[lower] * (1 - weight) + ordered[upper] * weight, 3)


def valid_announce(payload: dict) -> tuple[bool, str]:
    for key in ("device_id", "name", "service", "roles", "api_version", "host", "port", "features"):
        if key not in payload:
            return False, f"MISSING_{key}"
    if payload.get("service") not in SERVICES:
        return False, "SERVICE_UNKNOWN"
    if not payload.get("roles") or any(r not in ROLES for r in payload["roles"]):
        return False, "ROLE_UNKNOWN"
    if not isinstance(payload.get("features"), dict) or not payload["features"]:
        return False, "FEATURES_INVALID"
    group = [payload.get(k) for k in ("michi_id", "public_key", "signature", "timestamp_ms", "nonce")]
    present = [bool(v) for v in group]
    if any(present) and not all(present):
        return False, "PARTIAL_IDENTITY_GROUP"
    if all(present):
        if len(payload["michi_id"]) != 43 or len(payload["public_key"]) != 43:
            return False, "IDENTITY_LENGTH"
        if len(payload["signature"]) != 86 or len(payload["nonce"]) < 22:
            return False, "SIGNATURE_OR_NONCE_LENGTH"
        if abs(int(time.time() * 1000) - int(payload["timestamp_ms"])) > 90_000:
            return False, "TIMESTAMP_OUT_OF_WINDOW"
    return True, "OK"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--group", default=GROUP)
    parser.add_argument("--port", type=int, default=PORT)
    parser.add_argument("--seconds", type=float, default=20.0)
    parser.add_argument("--interface", default="")
    parser.add_argument("--expect-michi-id", default="")
    args = parser.parse_args()

    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.bind(("", args.port))
    mreq = struct.pack("4s4s", socket.inet_aton(args.group), socket.inet_aton("0.0.0.0"))
    if args.interface:
        mreq = struct.pack(
            "4s4s", socket.inet_aton(args.group), socket.inet_aton(args.interface)
        )
    sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, mreq)
    sock.settimeout(0.5)

    started = time.monotonic()
    deadline = started + args.seconds
    records = []
    first_by_id: dict[str, float] = {}
    rejected = 0
    loopback = 0
    while time.monotonic() < deadline:
        try:
            data, address = sock.recvfrom(8192)
        except socket.timeout:
            continue
        received = time.monotonic()
        try:
            payload = json.loads(data.decode("utf-8"))
        except Exception:
            rejected += 1
            continue
        valid, reason = valid_announce(payload)
        if not valid:
            rejected += 1
            continue
        if address[0].startswith("127.") or address[0] == "::1":
            loopback += 1
            continue
        michi_id = payload.get("michi_id", "")
        if args.expect_michi_id and michi_id != args.expect_michi_id:
            rejected += 1
            continue
        key = michi_id or payload.get("device_id", "")
        first_by_id.setdefault(key, received - started)
        records.append({
            "at_s": round(received - started, 3),
            "source": address[0],
            "service": payload.get("service"),
            "michi_id": michi_id,
            "device_id": payload.get("device_id"),
            "port": payload.get("port"),
            "signed": bool(michi_id),
        })

    sock.close()
    detections = list(first_by_id.values())
    gaps = [
        round(records[i]["at_s"] - records[i - 1]["at_s"], 3)
        for i in range(1, len(records))
    ]
    result = {
        "scope": "REAL_NETWORK_PROBE",
        "group": args.group,
        "port": args.port,
        "seconds": args.seconds,
        "packets": len(records),
        "rejected": rejected,
        "loopback_packets_excluded": loopback,
        "unique_identities": len(first_by_id),
        "detection_s": {
            "p50": percentile(detections, 0.50),
            "p95": percentile(detections, 0.95),
            "min": round(min(detections), 3) if detections else None,
            "max": round(max(detections), 3) if detections else None,
        },
        "arrival_gap_s": {
            "p50": percentile(gaps, 0.50),
            "p95": percentile(gaps, 0.95),
            "mean": round(mean(gaps), 3) if gaps else None,
        },
        "identities": [
            {"key": k, "first_seen_s": round(v, 3)} for k, v in sorted(first_by_id.items())
        ],
        "evidence_level": "REAL_NETWORK" if records else "NOT_RUN",
        "limits": [
            "A loopback-only capture is not LAN evidence.",
            "A LAN without a Micro/Player/Stream announcement is NOT_RUN, not PASS.",
            "This probe does not verify Ed25519/BLAKE3 itself; Mobile verifies it.",
        ],
    }
    print(json.dumps(result, indent=2, ensure_ascii=False))
    return 0 if records else 2


if __name__ == "__main__":
    raise SystemExit(main())
