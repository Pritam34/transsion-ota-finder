"""GitHub-ready models.json catalog lookup, verification, and deduplication."""

from __future__ import annotations

import datetime
import hashlib
import json
import os
from typing import Any, Dict, Optional

import requests


def make_catalog_key(brand: str, model: str, device: str, build_id: str) -> str:
    parts = [brand.strip().lower(), model.strip().lower(), device.strip().lower(), build_id.strip()]
    return "|".join(parts)


def load_catalog(path_or_url: str, timeout: int = 20) -> Dict[str, Any]:
    if path_or_url.startswith(("http://", "https://")):
        resp = requests.get(path_or_url, timeout=timeout)
        resp.raise_for_status()
        data = resp.json()
    else:
        if not os.path.exists(path_or_url):
            return {"schema_version": 1, "entries": {}}
        with open(path_or_url, "r", encoding="utf-8") as fh:
            data = json.load(fh)
    if "entries" not in data or not isinstance(data["entries"], dict):
        data = {"schema_version": 1, "entries": {}}
    return data


def save_catalog(path: str, data: Dict[str, Any]) -> None:
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(data, fh, indent=2, sort_keys=True, ensure_ascii=False)
        fh.write("\n")


def lookup_entry(
    catalog: Dict[str, Any],
    brand: str,
    model: str,
    device: str,
    build_id: str,
) -> Optional[Dict[str, Any]]:
    key = make_catalog_key(brand, model, device, build_id)
    return catalog.get("entries", {}).get(key)


def record_entry(
    catalog: Dict[str, Any],
    *,
    brand: str,
    model: str,
    device: str,
    build_id: str,
    fingerprint: str = "",
    ota_type: str = "",
    ota_url: str = "",
    base_build: str = "",
    partitions: Optional[Dict[str, Dict[str, Any]]] = None,
) -> tuple[str, bool]:
    """Insert or merge a verified build entry.

    Returns (key, changed). Refuses to overwrite an existing partition with a
    conflicting SHA-256 so duplicates/corrupted uploads are caught automatically.
    """
    entries = catalog.setdefault("entries", {})
    key = make_catalog_key(brand, model, device, build_id)
    now = datetime.datetime.now(datetime.timezone.utc).isoformat()
    existing = entries.get(key)
    new_parts = partitions or {}

    if existing is None:
        entries[key] = {
            "brand": brand.strip(),
            "model": model.strip(),
            "device": device.strip(),
            "build_id": build_id.strip(),
            "fingerprint": fingerprint.strip(),
            "ota_type": ota_type,
            "ota_url": ota_url,
            "base_build": base_build,
            "partitions": new_parts,
            "updated_at": now,
        }
        return key, True

    changed = False
    merged_parts = existing.setdefault("partitions", {})
    for pname, pinfo in new_parts.items():
        cur = merged_parts.get(pname)
        if cur is not None:
            if cur.get("sha256") and pinfo.get("sha256") and cur["sha256"] != pinfo["sha256"]:
                raise ValueError(
                    f"Conflicting SHA-256 for {key} partition '{pname}': "
                    f"existing={cur['sha256']} vs new={pinfo['sha256']}"
                )
            continue
        merged_parts[pname] = pinfo
        changed = True

    if ota_url and not existing.get("ota_url"):
        existing["ota_url"] = ota_url
        changed = True
    if ota_type and not existing.get("ota_type"):
        existing["ota_type"] = ota_type
        changed = True
    if fingerprint and not existing.get("fingerprint"):
        existing["fingerprint"] = fingerprint
        changed = True
    if changed:
        existing["updated_at"] = now
    return key, changed


def verify_file_sha256(path: str, expected_sha256: str) -> bool:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest().lower() == expected_sha256.strip().lower()
