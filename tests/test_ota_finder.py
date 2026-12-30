"""End-to-end tests for ota_finder (Protobuf, Check-in, CrAU payload, HTTP Range, Catalog)."""

from __future__ import annotations

import bz2
import hashlib
import http.server
import json
import lzma
import os
import struct
import tempfile
import threading
import unittest
import zipfile
from compression import zstd as stdlib_zstd

from ota_finder import catalog, checkin, payload, proto


def _build_synthetic_crau(partitions_spec, minor_version: int = 0) -> bytes:
    """Build a valid CrAU v2 payload.bin for testing."""
    block_size = 4096
    blobs = bytearray()
    part_msgs = []

    for name, img_bytes, ops_kind, old_bytes in partitions_spec:
        assert len(img_bytes) % block_size == 0
        op_msgs = []
        if ops_kind == "REPLACE":
            data_off = len(blobs)
            blobs.extend(img_bytes)
            op_msgs.append(
                b"".join([
                    proto.encode_varint_field(1, 0, omit_zero=False),  # REPLACE
                    proto.encode_varint_field(2, data_off, omit_zero=False),
                    proto.encode_varint_field(3, len(img_bytes)),
                    proto.encode_message_field(6, proto.encode_varint_field(1, 0, omit_zero=False) + proto.encode_varint_field(2, len(img_bytes) // block_size)),
                    proto.encode_bytes_field(8, hashlib.sha256(img_bytes).digest()),
                ])
            )
        elif ops_kind == "REPLACE_XZ":
            comp = lzma.compress(img_bytes)
            data_off = len(blobs)
            blobs.extend(comp)
            op_msgs.append(
                b"".join([
                    proto.encode_varint_field(1, 8),  # REPLACE_XZ
                    proto.encode_varint_field(2, data_off, omit_zero=False),
                    proto.encode_varint_field(3, len(comp)),
                    proto.encode_message_field(6, proto.encode_varint_field(1, 0, omit_zero=False) + proto.encode_varint_field(2, len(img_bytes) // block_size)),
                    proto.encode_bytes_field(8, hashlib.sha256(comp).digest()),
                ])
            )
        elif ops_kind == "REPLACE_BZ":
            comp = bz2.compress(img_bytes)
            data_off = len(blobs)
            blobs.extend(comp)
            op_msgs.append(
                b"".join([
                    proto.encode_varint_field(1, 1),  # REPLACE_BZ
                    proto.encode_varint_field(2, data_off, omit_zero=False),
                    proto.encode_varint_field(3, len(comp)),
                    proto.encode_message_field(6, proto.encode_varint_field(1, 0, omit_zero=False) + proto.encode_varint_field(2, len(img_bytes) // block_size)),
                    proto.encode_bytes_field(8, hashlib.sha256(comp).digest()),
                ])
            )
        elif ops_kind == "REPLACE_ZSTD":
            comp = stdlib_zstd.compress(img_bytes)
            data_off = len(blobs)
            blobs.extend(comp)
            op_msgs.append(
                b"".join([
                    proto.encode_varint_field(1, 14),  # REPLACE_ZSTD
                    proto.encode_varint_field(2, data_off, omit_zero=False),
                    proto.encode_varint_field(3, len(comp)),
                    proto.encode_message_field(6, proto.encode_varint_field(1, 0, omit_zero=False) + proto.encode_varint_field(2, len(img_bytes) // block_size)),
                    proto.encode_bytes_field(8, hashlib.sha256(comp).digest()),
                ])
            )
        elif ops_kind == "SOURCE_COPY":
            op_msgs.append(
                b"".join([
                    proto.encode_varint_field(1, 4),  # SOURCE_COPY
                    proto.encode_message_field(4, proto.encode_varint_field(1, 0, omit_zero=False) + proto.encode_varint_field(2, len(img_bytes) // block_size)),
                    proto.encode_message_field(6, proto.encode_varint_field(1, 0, omit_zero=False) + proto.encode_varint_field(2, len(img_bytes) // block_size)),
                    proto.encode_bytes_field(9, hashlib.sha256(old_bytes).digest()),
                ])
            )
        elif ops_kind == "SOURCE_BSDIFF":
            # Build a real BSDF2 (uncompressed streams) patch turning old_bytes -> img_bytes
            diff_bytes = bytes((n - o) & 0xFF for n, o in zip(img_bytes, old_bytes))
            ctrl_bytes = struct.pack("<QQQ", len(diff_bytes), 0, 0)
            patch = b"BSDF2\x00\x00\x00" + struct.pack("<QQQ", len(ctrl_bytes), len(diff_bytes), len(img_bytes)) + ctrl_bytes + diff_bytes
            data_off = len(blobs)
            blobs.extend(patch)
            op_msgs.append(
                b"".join([
                    proto.encode_varint_field(1, 5),  # SOURCE_BSDIFF
                    proto.encode_varint_field(2, data_off, omit_zero=False),
                    proto.encode_varint_field(3, len(patch)),
                    proto.encode_message_field(4, proto.encode_varint_field(1, 0, omit_zero=False) + proto.encode_varint_field(2, len(old_bytes) // block_size)),
                    proto.encode_message_field(6, proto.encode_varint_field(1, 0, omit_zero=False) + proto.encode_varint_field(2, len(img_bytes) // block_size)),
                    proto.encode_bytes_field(8, hashlib.sha256(patch).digest()),
                    proto.encode_bytes_field(9, hashlib.sha256(old_bytes).digest()),
                ])
            )

        new_info = proto.encode_varint_field(1, len(img_bytes)) + proto.encode_bytes_field(2, hashlib.sha256(img_bytes).digest())
        p_parts = [
            proto.encode_string_field(1, name),
            proto.encode_message_field(7, new_info),
        ]
        if old_bytes is not None:
            old_info = proto.encode_varint_field(1, len(old_bytes)) + proto.encode_bytes_field(2, hashlib.sha256(old_bytes).digest())
            p_parts.append(proto.encode_message_field(10, old_info))
        for op_m in op_msgs:
            p_parts.append(proto.encode_message_field(8, op_m))
        part_msgs.append(b"".join(p_parts))

    manifest = b"".join([
        proto.encode_varint_field(3, block_size),
        proto.encode_varint_field(12, minor_version, omit_zero=False),
        proto.encode_varint_field(14, 1735600000),
        *[proto.encode_message_field(13, pm) for pm in part_msgs],
    ])
    header = b"CrAU" + struct.pack(">QQI", 2, len(manifest), 0)
    return header + manifest + bytes(blobs)


class _RangeFileHandler(http.server.SimpleHTTPRequestHandler):
    def log_message(self, format, *args):  # noqa: A002
        pass

    def do_HEAD(self):
        path = self.translate_path(self.path)
        if not os.path.isfile(path):
            self.send_response(404)
            self.end_headers()
            return
        size = os.path.getsize(path)
        self.send_response(200)
        self.send_header("Content-Length", str(size))
        self.send_header("Accept-Ranges", "bytes")
        self.end_headers()

    def do_GET(self):
        path = self.translate_path(self.path)
        if not os.path.isfile(path):
            self.send_response(404)
            self.end_headers()
            return
        size = os.path.getsize(path)
        rng = self.headers.get("Range")
        if rng and rng.startswith("bytes="):
            start_s, end_s = rng[6:].split("-", 1)
            start = int(start_s)
            end = int(end_s) if end_s else size - 1
            length = end - start + 1
            with open(path, "rb") as fh:
                fh.seek(start)
                chunk = fh.read(length)
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
            self.send_header("Content-Length", str(len(chunk)))
            self.send_header("Accept-Ranges", "bytes")
            self.end_headers()
            self.wfile.write(chunk)
        else:
            super().do_GET()


class OtaFinderTests(unittest.TestCase):
    def test_protobuf_roundtrip_and_checkin_decode(self):
        profile = checkin.DeviceProfile(
            fingerprint="Infinix/X6871-OP/Infinix-X6871:14/UP1A.231005.007/240520V1234:user/release-keys",
            brand="Infinix",
            manufacturer="INFINIX MOBILITY LIMITED",
            model="Infinix X6871",
            device="Infinix-X6871",
            product="X6871-OP",
            build_id="X6871-H8912ABC-U-OP-240520V1234",
            sdk_version=34,
            timestamp=1716163200,
        )
        req = checkin.build_checkin_request(profile)
        top = proto.decode_message(req)
        self.assertEqual(proto.get_varint(top, 14), 3)
        ck = proto.decode_message(proto.get_bytes(top, 4))
        bld = proto.decode_message(proto.get_bytes(ck, 1))
        self.assertEqual(proto.get_string(bld, 1), profile.fingerprint)
        self.assertEqual(proto.get_string(bld, 9), profile.device)
        self.assertEqual(proto.get_varint(bld, 10), 34)

        # Build synthetic AndroidCheckinResponse with an OTA URL
        ota_url = "https://android.googleapis.com/packages/ota-api/package/deadbeef1234.zip"
        s1 = proto.encode_bytes_field(1, b"update_url") + proto.encode_bytes_field(2, ota_url.encode())
        s2 = proto.encode_bytes_field(1, b"update_title") + proto.encode_bytes_field(2, b"XOS 14.5")
        resp = b"".join([
            proto.encode_bool_field(1, True),
            proto.encode_varint_field(3, 1735600000000),
            proto.encode_string_field(4, "1-abc"),
            proto.encode_message_field(5, s1),
            proto.encode_message_field(5, s2),
            proto.encode_fixed64_field(7, 1234567890123456),
            proto.encode_fixed64_field(8, 9876543210987654),
        ])
        decoded = checkin.decode_checkin_response(resp)
        self.assertTrue(decoded.stats_ok)
        self.assertEqual(decoded.android_id, 1234567890123456)
        self.assertEqual(decoded.settings["update_title"], "XOS 14.5")
        self.assertEqual(len(decoded.ota_candidates), 1)
        self.assertEqual(decoded.ota_candidates[0]["url"], ota_url)

    def test_full_payload_http_range_extract_and_verify(self):
        boot_img = b"BOOT" * 2048      # 8192 bytes
        init_boot_img = b"INIT" * 1024 # 4096 bytes
        vendor_img = b"VEND" * 1024    # 4096 bytes
        zstd_img = b"ZSTD" * 1024      # 4096 bytes
        payload_bytes = _build_synthetic_crau([
            ("boot", boot_img, "REPLACE_XZ", None),
            ("init_boot", init_boot_img, "REPLACE_BZ", None),
            ("vendor_boot", vendor_img, "REPLACE", None),
            ("dtbo", zstd_img, "REPLACE_ZSTD", None),
        ])

        with tempfile.TemporaryDirectory() as tmp:
            zip_path = os.path.join(tmp, "ota.zip")
            with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
                zf.writestr("META-INF/com/android/metadata", "ota-type=AB\n")
                zf.writestr("payload.bin", payload_bytes)
                zf.writestr("payload_properties.txt", "FILE_HASH=test\n")

            handler = lambda *a, **kw: _RangeFileHandler(*a, directory=tmp, **kw)
            server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
            port = server.server_address[1]
            t = threading.Thread(target=server.serve_forever, daemon=True)
            t.start()
            try:
                url = f"http://127.0.0.1:{port}/ota.zip"
                out_dir = os.path.join(tmp, "out")
                results = payload.extract_partitions(url, out_dir, ["boot", "init_boot", "vendor_boot", "dtbo"])
                for pname, expected in [
                    ("boot", boot_img),
                    ("init_boot", init_boot_img),
                    ("vendor_boot", vendor_img),
                    ("dtbo", zstd_img),
                ]:
                    with open(results[pname]["path"], "rb") as rf:
                        self.assertEqual(rf.read(), expected)
                self.assertTrue(os.path.isfile(os.path.join(out_dir, "boot.img.sha256")))
                self.assertTrue(os.path.isfile(os.path.join(out_dir, "metadata.json")))
            finally:
                server.shutdown()
                server.server_close()

    def test_incremental_source_copy_and_bsdiff_chain(self):
        old_boot = b"OLD1" * 1024
        new_boot = b"NEW2" * 1024
        base_full = _build_synthetic_crau([("boot", old_boot, "REPLACE", None)], minor_version=0)
        inc_copy = _build_synthetic_crau([("boot", old_boot, "SOURCE_COPY", old_boot)], minor_version=8)
        inc_diff = _build_synthetic_crau([("boot", new_boot, "SOURCE_BSDIFF", old_boot)], minor_version=8)
        with tempfile.TemporaryDirectory() as tmp:
            full_bin = os.path.join(tmp, "full.bin")
            copy_bin = os.path.join(tmp, "copy.bin")
            diff_bin = os.path.join(tmp, "diff.bin")
            base_dir = os.path.join(tmp, "base")
            os.makedirs(base_dir)
            for pth, data in ((full_bin, base_full), (copy_bin, inc_copy), (diff_bin, inc_diff)):
                with open(pth, "wb") as f:
                    f.write(data)
            with open(os.path.join(base_dir, "boot.img"), "wb") as f:
                f.write(old_boot)

            res = payload.extract_partitions(copy_bin, os.path.join(tmp, "out1"), ["boot"], old_dir=base_dir)
            self.assertEqual(res["boot"]["sha256"], hashlib.sha256(old_boot).hexdigest())

            # Chained FULL -> COPY -> BSDF2 produces verified new_boot
            res2 = payload.extract_partition_chain([full_bin, copy_bin, diff_bin], os.path.join(tmp, "out2"), ["boot"])
            self.assertEqual(res2["boot"]["sha256"], hashlib.sha256(new_boot).hexdigest())
            # Without --old, incremental op fails clearly
            with self.assertRaises(RuntimeError):
                payload.extract_partitions(diff_bin, os.path.join(tmp, "out3"), ["boot"])

    def test_corrupt_blob_rejected_no_partial_file(self):
        boot_img = b"GOOD" * 1024
        raw = bytearray(_build_synthetic_crau([("boot", boot_img, "REPLACE", None)]))
        raw[-1] ^= 0xFF  # corrupt last byte
        with tempfile.TemporaryDirectory() as tmp:
            pbin = os.path.join(tmp, "bad.bin")
            with open(pbin, "wb") as f:
                f.write(raw)
            out_dir = os.path.join(tmp, "out")
            with self.assertRaises(ValueError):
                payload.extract_partitions(pbin, out_dir, ["boot"])
            self.assertFalse(os.path.exists(os.path.join(out_dir, "boot.img")))
            self.assertFalse(os.path.exists(os.path.join(out_dir, "boot.img.part")))

    def test_catalog_dedup_and_conflict(self):
        db = {"schema_version": 1, "entries": {}}
        key, changed = catalog.record_entry(
            db,
            brand="Infinix",
            model="Infinix X6871",
            device="Infinix-X6871",
            build_id="X6871-V100",
            ota_type="FULL",
            partitions={"boot": {"size": 67108864, "sha256": "aaa111", "url": "https://example/boot.img"}},
        )
        self.assertTrue(changed)
        # Identical upload -> deduplicated (no change)
        key2, changed2 = catalog.record_entry(
            db,
            brand="Infinix",
            model="Infinix X6871",
            device="Infinix-X6871",
            build_id="X6871-V100",
            partitions={"boot": {"size": 67108864, "sha256": "aaa111", "url": "https://example/boot.img"}},
        )
        self.assertEqual(key, key2)
        self.assertFalse(changed2)
        # Conflicting SHA-256 -> raises ValueError
        with self.assertRaises(ValueError):
            catalog.record_entry(
                db,
                brand="Infinix",
                model="Infinix X6871",
                device="Infinix-X6871",
                build_id="X6871-V100",
                partitions={"boot": {"size": 67108864, "sha256": "bbb222", "url": "https://example/bad.img"}},
            )


if __name__ == "__main__":
    unittest.main()
