"""Unified CLI for Transsion OTA Finder (Phase 1)."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import time
from typing import Optional

from . import catalog as cat
from . import checkin
from . import payload as pld


def _build_profile_from_args(args: argparse.Namespace) -> checkin.DeviceProfile:
    if getattr(args, "from_adb", False):
        return checkin.read_device_profile_from_adb(serial=getattr(args, "serial", None))
    if getattr(args, "profile", None):
        with open(args.profile, "r", encoding="utf-8") as fh:
            return checkin.DeviceProfile.from_dict(json.load(fh))
    if not getattr(args, "fingerprint", None):
        raise SystemExit("Provide --from-adb, --profile <json>, or --fingerprint <str>.")
    return checkin.DeviceProfile(
        fingerprint=args.fingerprint,
        brand=args.brand or "",
        manufacturer=args.manufacturer or args.brand or "",
        model=args.model or "",
        device=args.device or "",
        product=args.product or "",
        build_id=args.build_id or "",
        sdk_version=args.sdk or 34,
        timestamp=args.timestamp or 0,
        google_services=args.gms_version or 243333044,
        serial=args.device_serial or "",
        imei=args.imei or "",
        android_id=args.android_id or 0,
        security_token=args.security_token or 0,
        locale=args.locale or "en_US",
        timezone=args.timezone or "Asia/Kolkata",
    )


def _format_bytes(n: int) -> str:
    val = float(n)
    for unit in ("B", "KB", "MB", "GB"):
        if val < 1024.0 or unit == "GB":
            return f"{val:.1f} {unit}" if unit != "B" else f"{int(val)} B"
        val /= 1024.0
    return f"{n} B"


def cmd_device_info(args: argparse.Namespace) -> int:
    profile = checkin.read_device_profile_from_adb(serial=args.serial)
    data = profile.to_dict()
    if args.out:
        checkin.save_json(args.out, data)
        print(f"Saved device profile to {args.out}")
    print(json.dumps(data, indent=2, ensure_ascii=False))
    return 0


def cmd_probe(args: argparse.Namespace) -> int:
    profile = _build_profile_from_args(args)
    ident = profile.normalized_identity()

    # Check catalog cache first (avoids unnecessary server probes!)
    if args.catalog:
        try:
            db = cat.load_catalog(args.catalog)
            hit = cat.lookup_entry(db, ident["brand"], ident["model"], ident["device"], ident["build_id"])
            if hit:
                if args.json:
                    print(json.dumps({"cache_hit": True, "entry": hit}, indent=2))
                else:
                    print("=== CATALOG CACHE HIT (already verified!) ===")
                    print(f"Key: {cat.make_catalog_key(ident['brand'], ident['model'], ident['device'], ident['build_id'])}")
                    for pname, pinfo in hit.get("partitions", {}).items():
                        print(f"  - {pname}: sha256={pinfo.get('sha256', '')} url={pinfo.get('url', '')}")
                if not args.force_probe:
                    return 0
        except Exception as exc:
            print(f"[warn] Catalog lookup skipped: {exc}", file=sys.stderr)

    req_bytes = checkin.build_checkin_request(profile)
    if args.dry_run:
        info = {
            "dry_run": True,
            "endpoint": args.endpoint,
            "request_bytes": len(req_bytes),
            "profile": profile.to_dict(),
        }
        print(json.dumps(info, indent=2, ensure_ascii=False))
        return 0

    raw, res = checkin.send_checkin(profile, endpoint=args.endpoint, timeout=args.timeout)
    if args.dump_raw:
        with open(args.dump_raw, "wb") as fh:
            fh.write(raw)

    if args.json:
        print(json.dumps({"cache_hit": False, "request_bytes": len(req_bytes), "response": res.to_dict()}, indent=2))
        return 0

    print("=== GOOGLE CHECK-IN RESPONSE ===")
    print(f"Endpoint       : {res.endpoint}")
    print(f"HTTP Status    : {res.http_status}")
    print(f"Request / Resp : {len(req_bytes)} B / {res.response_size} B")
    print(f"stats_ok       : {res.stats_ok}")
    print(f"android_id     : {res.android_id}")
    print(f"digest         : {res.digest}")
    print(f"Settings count : {len(res.settings)}")
    if res.ota_candidates:
        print("\n=== OTA CANDIDATE URLS ===")
        for item in res.ota_candidates:
            print(f"  [{item['source']}] {item['url']}")
    else:
        print("\nNo OTA URL returned for this build/fingerprint.")
        print("Tip: Try --dump-settings to inspect all returned Gservices keys, or test 'grab-logcat' on a live device.")

    update_keys = {k: v for k, v in res.settings.items() if "update" in k.lower() or "ota" in k.lower()}
    if update_keys and not args.dump_settings:
        print("\n=== UPDATE-RELATED SETTINGS ===")
        for k in sorted(update_keys):
            print(f"  {k} = {update_keys[k]}")

    if args.dump_settings:
        print("\n=== ALL GSERVICES SETTINGS ===")
        for k in sorted(res.settings):
            print(f"  {k} = {res.settings[k]}")

    if res.raw_intents:
        print("\n=== RAW INTENT STRINGS ===")
        for line in res.raw_intents[:50]:
            print(f"  {line}")
    return 0


def cmd_inspect(args: argparse.Namespace) -> int:
    reader, kind = pld.open_payload_reader(args.source, timeout=args.timeout)
    try:
        manifest = pld.parse_payload_manifest(reader)
        summary = manifest.to_summary()
        summary["source_kind"] = kind
        downloaded = None
        if isinstance(reader, pld.SliceReader) and isinstance(reader._inner, pld.HttpRangeReader):
            downloaded = reader._inner.bytes_downloaded
        elif isinstance(reader, pld.HttpRangeReader):
            downloaded = reader.bytes_downloaded
        if downloaded is not None:
            summary["http_bytes_downloaded"] = downloaded

        if args.json:
            print(json.dumps(summary, indent=2))
            return 0

        print(f"=== PAYLOAD MANIFEST ({summary['ota_type']}) ===")
        print(f"Source type     : {kind}")
        print(f"Payload version : v{manifest.version} (minor_version={manifest.minor_version})")
        print(f"Block size      : {manifest.block_size}")
        print(f"Partitions      : {len(manifest.partitions)}")
        if downloaded is not None:
            print(f"HTTP downloaded : {_format_bytes(downloaded)} (manifest only!)")
        print()
        print(f"{'PARTITION':<18} {'NEW SIZE':>11} {'STANDALONE':>11} {'OPS':<30} SHA-256")
        print("-" * 105)
        for p in manifest.partitions:
            ops_str = ", ".join(f"{k}:{v}" for k, v in p.op_counts.items())
            mode = "YES" if p.extractable_standalone else ("WITH_OLD" if p.extractable_with_old else "DIFF_TOOL")
            sha_short = p.new_sha256[:16] + "..." if p.new_sha256 else "-"
            print(f"{p.name:<18} {_format_bytes(p.new_size):>11} {mode:>11} {ops_str:<30} {sha_short}")
        return 0
    finally:
        reader.close()


def cmd_chain(args: argparse.Namespace) -> int:
    profile = _build_profile_from_args(args)
    chain = checkin.resolve_ota_chain(
        profile,
        max_hops=args.max_hops,
        probes_per_hop=args.probes,
        workers=args.workers,
        timeout=args.timeout,
        on_status=(None if args.json else lambda msg: print(f"  {msg}")),
    )
    if args.json:
        print(json.dumps({"hops": len(chain), "chain": chain}, indent=2))
        return 0
    if not chain:
        print("No OTA chain found for this profile.")
        return 1
    print(f"\n=== OTA CHAIN ({len(chain)} hop(s)) ===")
    for item in chain:
        kind = "DELTA" if item["is_incremental"] else "FULL"
        print(f"  [{item['hop']}] {kind:<5} | {item['title']} ({item['size']}) patch={item['security_patch']}")
        print(f"      URL: {item['url']}")
    if args.extract:
        parts = [p.strip() for p in args.extract.split(",") if p.strip()]
        out_dir = args.out or "out_latest"
        print(f"\n=== EXTRACTING LATEST ({parts}) VIA CHAIN ===")
        res = pld.extract_partition_chain(
            [c["url"] for c in chain],
            out_dir,
            parts,
            timeout=args.timeout,
            on_status=lambda m: print(f"  {m}"),
        )
        for name, info in res.items():
            print(f"  OK {name}.img ({_format_bytes(int(info['size']))}) sha256={info['sha256']}")
    return 0


def cmd_extract(args: argparse.Namespace) -> int:
    parts = [p.strip() for p in args.partitions.split(",") if p.strip()]
    if not parts:
        raise SystemExit("Specify at least one partition with -p (e.g. -p boot,init_boot).")
    results = pld.extract_partitions(
        source=args.source,
        out_dir=args.out,
        partition_names=parts,
        old_dir=args.old,
        timeout=args.timeout,
    )
    if args.json:
        print(json.dumps(results, indent=2))
        return 0
    print("=== EXTRACTION & SHA-256 VERIFICATION PASSED ===")
    for name, info in results.items():
        vflag = "MATCHED MANIFEST" if info["verified_against_manifest"] else "COMPUTED (no manifest hash)"
        print(f"  {name}.img ({_format_bytes(int(info['size']))}) -> {info['path']}")
        print(f"    SHA-256: {info['sha256']} [{vflag}]")
    print(f"  Metadata saved to {args.out}/metadata.json")
    return 0


def cmd_grab_logcat(args: argparse.Namespace) -> int:
    cmd = ["adb"]
    if args.serial:
        cmd.extend(["-s", args.serial])
    cmd.extend(["logcat", "-v", "time"])
    print("Watching adb logcat for OTA / Transsion update URLs...")
    print("Open Settings -> System -> System Update and tap 'Check for Update' now.")
    url_re = re.compile(
        r"https?://[^\s\"'<>]*(?:android\.googleapis\.com/packages/ota-api/package|shalltry\.com|transsion\.com)[^\s\"'<>]*",
        re.I,
    )
    seen = set()
    start = time.monotonic()
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, errors="replace")
    try:
        assert proc.stdout is not None
        for line in proc.stdout:
            if args.timeout and (time.monotonic() - start) > args.timeout:
                print("\nTimeout reached.")
                break
            for url in url_re.findall(line):
                if url not in seen:
                    seen.add(url)
                    print(f"\n[CAPTURED] {url}")
                    if args.auto_inspect and "ota-api/package" in url:
                        try:
                            ns = argparse.Namespace(source=url, timeout=30, json=False)
                            cmd_inspect(ns)
                        except Exception as exc:
                            print(f"  [inspect error] {exc}")
    except KeyboardInterrupt:
        print("\nStopped.")
    finally:
        proc.terminate()
    print(f"\nTotal unique URLs captured: {len(seen)}")
    return 0


def cmd_catalog_check(args: argparse.Namespace) -> int:
    db = cat.load_catalog(args.catalog)
    hit = cat.lookup_entry(db, args.brand, args.model, args.device, args.build_id)
    if hit:
        print(json.dumps({"found": True, "entry": hit}, indent=2, ensure_ascii=False))
        return 0
    print(json.dumps({"found": False}, indent=2))
    return 1


def cmd_catalog_add(args: argparse.Namespace) -> int:
    db = cat.load_catalog(args.catalog)
    with open(args.metadata, "r", encoding="utf-8") as fh:
        meta = json.load(fh)
    parts = {}
    for pname, pinfo in meta.get("partitions", {}).items():
        parts[pname] = {
            "size": pinfo["size"],
            "sha256": pinfo["sha256"],
            "url": f"{args.release_base_url.rstrip('/')}/{pname}.img" if args.release_base_url else "",
        }
    key, changed = cat.record_entry(
        db,
        brand=args.brand,
        model=args.model,
        device=args.device,
        build_id=args.build_id,
        fingerprint=args.fingerprint or "",
        ota_type=meta.get("ota_type", ""),
        ota_url=args.ota_url or "",
        base_build=args.base_build or "",
        partitions=parts,
    )
    if changed:
        cat.save_catalog(args.catalog, db)
        print(f"Updated catalog entry: {key}")
    else:
        print(f"No changes (duplicate already verified): {key}")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="ota-finder",
        description="Transsion (Infinix / Tecno / Itel) OTA Prober & Verified boot/init_boot Extractor",
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_dev = sub.add_parser("device-info", help="Read device profile via non-root ADB")
    p_dev.add_argument("--serial", help="ADB device serial")
    p_dev.add_argument("--out", help="Write profile JSON to file")
    p_dev.set_defaults(func=cmd_device_info)

    p_probe = sub.add_parser("probe", help="Query Google Check-in Protobuf endpoint (checks catalog first)")
    p_probe.add_argument("--from-adb", action="store_true", help="Read profile from connected ADB device")
    p_probe.add_argument("--serial", help="ADB device serial")
    p_probe.add_argument("--profile", help="Path to device profile JSON")
    p_probe.add_argument("--fingerprint", help="ro.build.fingerprint")
    p_probe.add_argument("--brand", help="ro.product.brand")
    p_probe.add_argument("--manufacturer", help="ro.product.manufacturer")
    p_probe.add_argument("--model", help="ro.product.model")
    p_probe.add_argument("--device", help="ro.product.device")
    p_probe.add_argument("--product", help="ro.product.name")
    p_probe.add_argument("--build-id", dest="build_id", help="ro.build.display.id")
    p_probe.add_argument("--sdk", type=int, help="ro.build.version.sdk")
    p_probe.add_argument("--timestamp", type=int, help="ro.build.date.utc")
    p_probe.add_argument("--gms-version", dest="gms_version", type=int, help="GMS versionCode")
    p_probe.add_argument("--device-serial", dest="device_serial", help="Optional hardware serial")
    p_probe.add_argument("--imei", help="Optional IMEI")
    p_probe.add_argument("--android-id", dest="android_id", type=int, help="Existing Android ID")
    p_probe.add_argument("--security-token", dest="security_token", type=int, help="Existing security token")
    p_probe.add_argument("--locale", help="Locale (default en_US)")
    p_probe.add_argument("--timezone", help="Timezone (default Asia/Kolkata)")
    p_probe.add_argument("--catalog", help="Local path or GitHub raw URL for models.json cache")
    p_probe.add_argument("--force-probe", action="store_true", help="Probe server even on catalog hit")
    p_probe.add_argument("--endpoint", default=checkin.CHECKIN_URL, help="Check-in URL")
    p_probe.add_argument("--timeout", type=int, default=30, help="HTTP timeout (seconds)")
    p_probe.add_argument("--dry-run", action="store_true", help="Inspect request without sending")
    p_probe.add_argument("--dump-raw", help="Save raw protobuf response bytes to file")
    p_probe.add_argument("--dump-settings", action="store_true", help="Show all returned Gservices settings")
    p_probe.add_argument("--json", action="store_true", help="Output JSON")
    p_probe.set_defaults(func=cmd_probe)

    p_ins = sub.add_parser("inspect", help="Inspect local payload.bin / .zip or remote OTA URL via HTTP Range")
    p_ins.add_argument("source", help="Path or HTTP(S) URL")
    p_ins.add_argument("--timeout", type=int, default=60, help="HTTP timeout (seconds)")
    p_ins.add_argument("--json", action="store_true", help="Output JSON")
    p_ins.set_defaults(func=cmd_inspect)

    p_chain = sub.add_parser("chain", help="Follow FULL -> DELTA incremental chain with staged-rollout probing")
    p_chain.add_argument("--from-adb", action="store_true", help="Read profile from connected ADB device")
    p_chain.add_argument("--serial", help="ADB device serial")
    p_chain.add_argument("--profile", help="Path to device profile JSON")
    p_chain.add_argument("--fingerprint", help="ro.build.fingerprint")
    p_chain.add_argument("--brand", help="ro.product.brand")
    p_chain.add_argument("--manufacturer", help="ro.product.manufacturer")
    p_chain.add_argument("--model", help="ro.product.model")
    p_chain.add_argument("--device", help="ro.product.device")
    p_chain.add_argument("--product", help="ro.product.name")
    p_chain.add_argument("--build-id", dest="build_id", help="ro.build.display.id")
    p_chain.add_argument("--sdk", type=int, help="ro.build.version.sdk")
    p_chain.add_argument("--timestamp", type=int, default=1672531200, help="Base timestamp (default 2023-01-01)")
    p_chain.add_argument("--gms-version", dest="gms_version", type=int, help="GMS versionCode")
    p_chain.add_argument("--device-serial", dest="device_serial", help="Optional hardware serial")
    p_chain.add_argument("--imei", help="Optional IMEI")
    p_chain.add_argument("--android-id", dest="android_id", type=int, help="Existing Android ID")
    p_chain.add_argument("--security-token", dest="security_token", type=int, help="Existing security token")
    p_chain.add_argument("--locale", help="Locale (default en_US)")
    p_chain.add_argument("--timezone", help="Timezone (default Asia/Kolkata)")
    p_chain.add_argument("--max-hops", dest="max_hops", type=int, default=6)
    p_chain.add_argument("--probes", type=int, default=24, help="Random android_id=0 probes per delta hop")
    p_chain.add_argument("--workers", type=int, default=6, help="Concurrent probes per hop")
    p_chain.add_argument("--extract", help="Comma-separated partitions to extract from latest build")
    p_chain.add_argument("-o", "--out", help="Output directory for --extract")
    p_chain.add_argument("--timeout", type=int, default=30, help="HTTP timeout (seconds)")
    p_chain.add_argument("--json", action="store_true", help="Output JSON")
    p_chain.set_defaults(func=cmd_chain)

    p_ext = sub.add_parser("extract", help="Extract & SHA-256 verify partitions (boot, init_boot, etc.)")
    p_ext.add_argument("source", help="Path or HTTP(S) URL")
    p_ext.add_argument("-p", "--partitions", default="boot,init_boot", help="Comma-separated partition names")
    p_ext.add_argument("-o", "--out", required=True, help="Output directory")
    p_ext.add_argument("--old", help="Directory with base images for SOURCE_COPY incremental ops")
    p_ext.add_argument("--timeout", type=int, default=60, help="HTTP timeout (seconds)")
    p_ext.add_argument("--json", action="store_true", help="Output JSON")
    p_ext.set_defaults(func=cmd_extract)

    p_log = sub.add_parser("grab-logcat", help="Watch non-root adb logcat for live OTA URLs")
    p_log.add_argument("--serial", help="ADB device serial")
    p_log.add_argument("--timeout", type=int, default=120, help="Seconds to watch (0 = unlimited)")
    p_log.add_argument("--auto-inspect", action="store_true", help="Auto-inspect captured googleapis OTA URLs")
    p_log.set_defaults(func=cmd_grab_logcat)

    p_cc = sub.add_parser("catalog-check", help="Check if verified build already exists in models.json")
    p_cc.add_argument("--catalog", required=True, help="Local path or GitHub raw URL")
    p_cc.add_argument("--brand", required=True)
    p_cc.add_argument("--model", required=True)
    p_cc.add_argument("--device", required=True)
    p_cc.add_argument("--build-id", dest="build_id", required=True)
    p_cc.set_defaults(func=cmd_catalog_check)

    p_ca = sub.add_parser("catalog-add", help="Merge verified metadata.json into models.json (with dedup)")
    p_ca.add_argument("--catalog", required=True)
    p_ca.add_argument("--metadata", required=True)
    p_ca.add_argument("--brand", required=True)
    p_ca.add_argument("--model", required=True)
    p_ca.add_argument("--device", required=True)
    p_ca.add_argument("--build-id", dest="build_id", required=True)
    p_ca.add_argument("--fingerprint", default="")
    p_ca.add_argument("--ota-url", dest="ota_url", default="")
    p_ca.add_argument("--base-build", dest="base_build", default="")
    p_ca.add_argument("--release-base-url", dest="release_base_url", default="")
    p_ca.set_defaults(func=cmd_catalog_add)

    return parser


def main(argv: Optional[list[str]] = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    return int(args.func(args))


if __name__ == "__main__":
    raise SystemExit(main())
