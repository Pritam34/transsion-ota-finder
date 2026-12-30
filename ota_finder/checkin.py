"""Google Android Check-in Protobuf prober for OTA URL discovery.

Queries https://android.clients.google.com/checkin with an AndroidCheckinRequest
built from device properties (either supplied manually, from JSON, or read over
non-root ADB) and transparently displays all returned Gservices settings and OTA
URLs.
"""

from __future__ import annotations

import dataclasses
import json
import re
import subprocess
import time
from typing import Any, Dict, List, Optional

import requests

from . import proto

CHECKIN_URL = "https://android.clients.google.com/checkin"
DEFAULT_DIGEST = "1-929a0dca0eee55513280171a8585da7dcd3700f8"
OTA_URL_RE = re.compile(r"https?://[^\s\"'<>]*(?:ota-api|googleapis\.com|shalltry\.com|transsion\.com)[^\s\"'<>]*", re.I)


@dataclasses.dataclass
class DeviceProfile:
    fingerprint: str
    brand: str = ""
    manufacturer: str = ""
    model: str = ""
    device: str = ""
    product: str = ""
    build_id: str = ""
    incremental: str = ""
    sdk_version: int = 34
    timestamp: int = 0
    security_patch: str = ""
    carrier: str = ""
    radio: str = ""
    bootloader: str = ""
    google_services: int = 243333044
    locale: str = "en_US"
    timezone: str = "Asia/Kolkata"
    serial: str = ""
    imei: str = ""
    android_id: int = 0
    security_token: int = 0
    ota_cert: str = ""
    ota_installed: bool = False
    user_agent: str = "Android-Checkin/2.0"

    def normalized_identity(self) -> Dict[str, str]:
        build_key = self.build_id or self.incremental or self.fingerprint
        return {
            "brand": self.brand.strip().lower(),
            "model": self.model.strip(),
            "device": self.device.strip(),
            "build_id": build_key.strip(),
            "fingerprint": self.fingerprint.strip(),
        }

    def to_dict(self) -> Dict[str, Any]:
        return dataclasses.asdict(self)

    @classmethod
    def from_dict(cls, raw: Dict[str, Any]) -> "DeviceProfile":
        valid = {f.name for f in dataclasses.fields(cls)}
        filtered = {k: v for k, v in raw.items() if k in valid}
        if "fingerprint" not in filtered or not filtered["fingerprint"]:
            raise ValueError("Device profile must include a non-empty 'fingerprint'")
        return cls(**filtered)


def build_checkin_request(profile: DeviceProfile) -> bytes:
    """Serialize AndroidCheckinRequest using verified AOSP checkin.proto field numbers."""
    # AndroidBuildProto
    build_msg = b"".join([
        proto.encode_string_field(1, profile.fingerprint),       # id (build fingerprint)
        proto.encode_string_field(2, profile.product),           # product
        proto.encode_string_field(3, profile.carrier),           # carrier
        proto.encode_string_field(4, profile.radio),             # radio
        proto.encode_string_field(5, profile.bootloader),        # bootloader
        proto.encode_string_field(6, "android-google"),          # client
        proto.encode_varint_field(7, profile.timestamp or int(time.time())),  # timestamp
        proto.encode_varint_field(8, profile.google_services),   # googleServices
        proto.encode_string_field(9, profile.device),            # device
        proto.encode_varint_field(10, profile.sdk_version),      # sdkVersion
        proto.encode_string_field(11, profile.model),            # model
        proto.encode_string_field(12, profile.manufacturer or profile.brand),  # manufacturer
        proto.encode_string_field(13, profile.product),          # buildProduct
        proto.encode_bool_field(14, profile.ota_installed),      # otaInstalled
    ])

    # AndroidCheckinProto
    checkin_proto = b"".join([
        proto.encode_message_field(1, build_msg),                # build
        proto.encode_varint_field(2, 0, omit_zero=False),        # last_checkin_msec
        proto.encode_varint_field(9, 0),                         # user_number
    ])

    # AndroidCheckinRequest
    parts = [
        proto.encode_string_field(1, profile.imei),              # imei
        proto.encode_varint_field(2, profile.android_id, omit_zero=False),  # id
        proto.encode_string_field(3, DEFAULT_DIGEST),            # digest
        proto.encode_message_field(4, checkin_proto),            # checkin
        proto.encode_string_field(6, profile.locale),            # locale
        proto.encode_string_field(12, profile.timezone),         # timeZone
        proto.encode_fixed64_field(13, profile.security_token, omit_zero=False),  # securityToken
        proto.encode_varint_field(14, 3),                        # version = 3
        proto.encode_string_field(16, profile.serial),           # serialNumber
        proto.encode_varint_field(20, 0),                        # fragment
        proto.encode_varint_field(22, 0),                        # userSerialNumber
    ]
    if profile.ota_cert:
        parts.append(proto.encode_string_field(15, profile.ota_cert))
    return b"".join(parts)


@dataclasses.dataclass
class CheckinResult:
    http_status: int
    stats_ok: bool
    time_msec: int
    digest: str
    android_id: int
    security_token: int
    settings: Dict[str, str]
    ota_candidates: List[Dict[str, str]]
    raw_intents: List[str]
    response_size: int
    endpoint: str

    def to_dict(self) -> Dict[str, Any]:
        return dataclasses.asdict(self)


def _extract_printable_strings(blob: bytes, min_len: int = 8) -> List[str]:
    text = blob.decode("utf-8", errors="ignore")
    return [m.group(0) for m in re.finditer(rf"[\x20-\x7e]{{{min_len},}}", text)]


def decode_checkin_response(raw: bytes, http_status: int = 200, endpoint: str = CHECKIN_URL) -> CheckinResult:
    """Decode AndroidCheckinResponse and extract all Gservices settings and OTA URLs."""
    top = proto.decode_message(raw)
    stats_ok = bool(proto.get_varint(top, 1, 0))
    time_msec = proto.to_signed64(proto.get_varint(top, 3, 0))
    digest = proto.get_string(top, 4, "")
    android_id = proto.get_fixed64(top, 7, 0)
    security_token = proto.get_fixed64(top, 8, 0)

    settings: Dict[str, str] = {}
    for entry in proto.get_all_bytes(top, 5):
        kv = proto.decode_message(entry)
        name = proto.get_bytes(kv, 1).decode("utf-8", errors="replace")
        val = proto.get_bytes(kv, 2).decode("utf-8", errors="replace")
        if name:
            settings[name] = val

    raw_intents: List[str] = []
    for intent_blob in proto.get_all_bytes(top, 2):
        raw_intents.extend(_extract_printable_strings(intent_blob))

    ota_candidates: List[Dict[str, str]] = []
    seen_urls = set()
    for key, val in settings.items():
        if "update" in key.lower() or "ota" in key.lower():
            for match in OTA_URL_RE.findall(val):
                if match not in seen_urls:
                    seen_urls.add(match)
                    ota_candidates.append({"source": f"setting:{key}", "url": match})
        elif "ota-api/package" in val:
            for match in OTA_URL_RE.findall(val):
                if match not in seen_urls:
                    seen_urls.add(match)
                    ota_candidates.append({"source": f"setting:{key}", "url": match})

    for line in raw_intents:
        for match in OTA_URL_RE.findall(line):
            if match not in seen_urls:
                seen_urls.add(match)
                ota_candidates.append({"source": "intent", "url": match})

    return CheckinResult(
        http_status=http_status,
        stats_ok=stats_ok,
        time_msec=time_msec,
        digest=digest,
        android_id=android_id,
        security_token=security_token,
        settings=settings,
        ota_candidates=ota_candidates,
        raw_intents=raw_intents,
        response_size=len(raw),
        endpoint=endpoint,
    )


def send_checkin(
    profile: DeviceProfile,
    endpoint: str = CHECKIN_URL,
    timeout: int = 30,
    session: Optional[requests.Session] = None,
) -> tuple[bytes, CheckinResult]:
    """Send Protobuf AndroidCheckinRequest and return (raw_response, decoded_result)."""
    payload = build_checkin_request(profile)
    headers = {
        "Content-Type": "application/x-protobuf",
        "Accept": "application/x-protobuf",
        "User-Agent": profile.user_agent,
    }
    client = session or requests
    resp = client.post(endpoint, data=payload, headers=headers, timeout=timeout)
    resp.raise_for_status()
    raw = resp.content
    return raw, decode_checkin_response(raw, http_status=resp.status_code, endpoint=endpoint)


def _adb_cmd(serial: Optional[str], *args: str) -> str:
    cmd = ["adb"]
    if serial:
        cmd.extend(["-s", serial])
    cmd.extend(args)
    out = subprocess.check_output(cmd, text=True, stderr=subprocess.DEVNULL, timeout=15)
    return out.strip()


def read_device_profile_from_adb(serial: Optional[str] = None) -> DeviceProfile:
    """Read device properties from a connected non-root Android phone via ADB."""
    props = [
        "ro.build.fingerprint",
        "ro.product.brand",
        "ro.product.manufacturer",
        "ro.product.model",
        "ro.product.device",
        "ro.product.name",
        "ro.build.display.id",
        "ro.build.version.incremental",
        "ro.build.version.sdk",
        "ro.build.date.utc",
        "ro.build.version.security_patch",
        "ro.boot.baseband",
        "ro.bootloader",
        "persist.sys.timezone",
        "persist.sys.locale",
    ]
    script = "; ".join(f'echo "{p}=$(getprop {p})"' for p in props)
    raw = _adb_cmd(serial, "shell", script)
    kv: Dict[str, str] = {}
    for line in raw.splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            kv[k.strip()] = v.strip()

    gms_ver = 243333044
    try:
        dump = _adb_cmd(serial, "shell", "dumpsys package com.google.android.gms | grep -m1 versionCode=")
        m = re.search(r"versionCode=(\d+)", dump)
        if m:
            gms_ver = int(m.group(1))
    except Exception:
        pass

    if not kv.get("ro.build.fingerprint"):
        raise RuntimeError("Could not read ro.build.fingerprint via ADB. Is the device authorized?")

    return DeviceProfile(
        fingerprint=kv["ro.build.fingerprint"],
        brand=kv.get("ro.product.brand", ""),
        manufacturer=kv.get("ro.product.manufacturer", ""),
        model=kv.get("ro.product.model", ""),
        device=kv.get("ro.product.device", ""),
        product=kv.get("ro.product.name", ""),
        build_id=kv.get("ro.build.display.id", "") or kv.get("ro.build.version.incremental", ""),
        incremental=kv.get("ro.build.version.incremental", ""),
        sdk_version=int(kv.get("ro.build.version.sdk") or "34"),
        timestamp=int(kv.get("ro.build.date.utc") or "0"),
        security_patch=kv.get("ro.build.version.security_patch", ""),
        radio=kv.get("ro.boot.baseband", ""),
        bootloader=kv.get("ro.bootloader", ""),
        timezone=kv.get("persist.sys.timezone") or "Asia/Kolkata",
        locale=(kv.get("persist.sys.locale") or "en_US").replace("-", "_"),
        google_services=gms_ver,
    )


def resolve_ota_chain(
    base_profile: DeviceProfile,
    max_hops: int = 6,
    probes_per_hop: int = 24,
    workers: int = 6,
    timeout: int = 20,
    on_status=None,
) -> List[Dict[str, Any]]:
    """Follow Full T-Card -> Incremental hop 1 -> hop 2 -> ... with staged-rollout probing."""
    from concurrent.futures import ThreadPoolExecutor, as_completed
    from .payload import read_zip_metadata

    chain: List[Dict[str, Any]] = []
    seen_urls = set()

    cur_profile = base_profile
    for hop in range(max_hops + 1):
        if on_status:
            on_status(f"Hop {hop}: probing {cur_profile.product} ({cur_profile.fingerprint[:38]}...)")

        hit: Optional[CheckinResult] = None
        if hop == 0:
            _, res = send_checkin(cur_profile, timeout=timeout)
            if res.ota_candidates:
                hit = res
        else:
            # Parallel fresh android_id=0 probes to catch staged percentage rollouts
            with ThreadPoolExecutor(max_workers=workers) as ex:
                remaining = probes_per_hop
                while remaining > 0 and hit is None:
                    batch = min(workers, remaining)
                    futs = [ex.submit(send_checkin, cur_profile, CHECKIN_URL, timeout) for _ in range(batch)]
                    remaining -= batch
                    for fut in as_completed(futs):
                        try:
                            _, r = fut.result()
                            if r.ota_candidates and hit is None:
                                hit = r
                        except Exception:
                            pass

        if hit is None:
            break
        url = hit.settings.get("update_url") or hit.ota_candidates[0]["url"]
        if url in seen_urls:
            break
        seen_urls.add(url)

        title = hit.settings.get("update_title", "")
        size = hit.settings.get("update_size", "")
        meta = read_zip_metadata(url, timeout=timeout)
        post_build = meta.get("post-build", "")
        post_ts = int(meta.get("post-timestamp", "0") or "0")
        post_sdk = int(meta.get("post-sdk-level", str(cur_profile.sdk_version)) or str(cur_profile.sdk_version))
        is_delta = bool(meta.get("pre-build")) or (hop > 0 and "tcard" not in title.lower())

        chain.append({
            "hop": hop,
            "is_incremental": is_delta,
            "title": title,
            "size": size,
            "url": url,
            "post_build": post_build,
            "post_timestamp": post_ts,
            "post_sdk_level": post_sdk,
            "post_osversion": meta.get("post-osversion", ""),
            "security_patch": meta.get("post-security-patch-level", ""),
            "pre_build": meta.get("pre-build", ""),
        })

        if not post_build or not post_ts:
            break
        cur_profile = dataclasses.replace(
            base_profile,
            fingerprint=post_build,
            timestamp=post_ts,
            sdk_version=post_sdk,
        )

    return chain


def save_json(path: str, data: Dict[str, Any]) -> None:
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(data, fh, indent=2, ensure_ascii=False)
