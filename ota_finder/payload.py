"""Pure-Python CrAU v2 payload.bin inspector & verified partition extractor.

Supports:
  - Local payload.bin files
  - Local OTA .zip files (stored payload.bin)
  - Remote HTTP/HTTPS OTA .zip URLs using HTTP Range requests (downloads ONLY
    the zip directory + manifest + requested partition blobs, NOT 5-8 GB!)

Extraction supports:
  - REPLACE (0), REPLACE_BZ (1), ZERO (6), DISCARD (7), REPLACE_XZ (8),
    REPLACE_ZSTD (14, via Python 3.14 stdlib compression.zstd)
  - SOURCE_COPY (4) when --old <base_images_dir> is supplied

Every blob's data_sha256_hash (if present) and every partition's final size and
new_partition_info.hash (SHA-256) are strictly verified before atomic rename.
"""

from __future__ import annotations

import bz2
import dataclasses
import hashlib
import json
import lzma
import os
import struct
import zipfile
import zlib
from typing import Callable, Dict, List, Optional, Protocol, Sequence
from urllib.parse import urlparse

import requests

from . import bsdiff, proto

try:
    from compression import zstd as _stdlib_zstd  # Python 3.14+
except ImportError:  # pragma: no cover
    _stdlib_zstd = None

CRAU_MAGIC = b"CrAU"
OP_NAMES = {
    0: "REPLACE",
    1: "REPLACE_BZ",
    2: "MOVE",
    3: "BSDIFF",
    4: "SOURCE_COPY",
    5: "SOURCE_BSDIFF",
    6: "ZERO",
    7: "DISCARD",
    8: "REPLACE_XZ",
    9: "PUFFDIFF",
    10: "BROTLI_BSDIFF",
    11: "ZUCCHINI",
    12: "LZ4DIFF_BSDIFF",
    13: "LZ4DIFF_PUFFDIFF",
    14: "REPLACE_ZSTD",
}
STANDALONE_OPS = {0, 1, 6, 7, 8, 14}
DIFF_OPS = {3, 5, 10}  # BSDIFF, SOURCE_BSDIFF, BROTLI_BSDIFF
COPY_WITH_OLD_OPS = STANDALONE_OPS | {4} | DIFF_OPS


class RangeReader(Protocol):
    total_size: int

    def read_at(self, offset: int, length: int) -> bytes: ...
    def close(self) -> None: ...


class LocalFileReader:
    def __init__(self, path: str) -> None:
        self._fh = open(path, "rb")
        self._fh.seek(0, os.SEEK_END)
        self.total_size = self._fh.tell()

    def read_at(self, offset: int, length: int) -> bytes:
        if length == 0:
            return b""
        if offset < 0 or offset + length > self.total_size:
            raise ValueError(f"Read out of bounds: offset={offset} length={length} size={self.total_size}")
        self._fh.seek(offset)
        data = self._fh.read(length)
        if len(data) != length:
            raise IOError(f"Short read at {offset}: expected {length}, got {len(data)}")
        return data

    def close(self) -> None:
        self._fh.close()


class HttpRangeReader:
    def __init__(self, url: str, timeout: int = 60, session: Optional[requests.Session] = None) -> None:
        self.url = url
        self.timeout = timeout
        self._session = session or requests.Session()
        self._owns_session = session is None
        self.bytes_downloaded = 0

        head = self._session.head(url, allow_redirects=True, timeout=timeout)
        if head.status_code < 400 and "Content-Length" in head.headers:
            self.total_size = int(head.headers["Content-Length"])
            self.url = head.url
            accept = head.headers.get("Accept-Ranges", "").lower()
            if accept == "none":
                raise RuntimeError("Remote server does not support HTTP Range requests (Accept-Ranges: none)")
        else:
            # Fallback: probe first byte via Range header
            probe = self._session.get(url, headers={"Range": "bytes=0-0"}, allow_redirects=True, timeout=timeout)
            if probe.status_code != 206 or "Content-Range" not in probe.headers:
                raise RuntimeError(
                    f"Remote server does not support HTTP Range requests (status={probe.status_code})"
                )
            self.url = probe.url
            self.total_size = int(probe.headers["Content-Range"].split("/")[-1])
            self.bytes_downloaded += len(probe.content)

    def read_at(self, offset: int, length: int) -> bytes:
        if length == 0:
            return b""
        if offset < 0 or offset + length > self.total_size:
            raise ValueError(f"HTTP Range out of bounds: offset={offset} length={length} size={self.total_size}")
        end = offset + length - 1
        resp = self._session.get(
            self.url,
            headers={"Range": f"bytes={offset}-{end}"},
            allow_redirects=True,
            timeout=self.timeout,
        )
        if resp.status_code != 206:
            raise RuntimeError(f"Expected HTTP 206 for Range {offset}-{end}, got {resp.status_code}")
        data = resp.content
        if len(data) != length:
            raise IOError(f"Short HTTP Range read: expected {length}, got {len(data)}")
        self.bytes_downloaded += len(data)
        return data

    def close(self) -> None:
        if self._owns_session:
            self._session.close()


class SliceReader:
    """View onto a sub-range [base_offset, base_offset + length) of a RangeReader."""

    def __init__(self, inner: RangeReader, base_offset: int, length: int) -> None:
        self._inner = inner
        self._base = base_offset
        self.total_size = length

    def read_at(self, offset: int, length: int) -> bytes:
        if offset < 0 or offset + length > self.total_size:
            raise ValueError(f"Slice read out of bounds: offset={offset} length={length} size={self.total_size}")
        return self._inner.read_at(self._base + offset, length)

    def close(self) -> None:
        self._inner.close()


def _find_zip_entry_offset(reader: RangeReader, target_name: str = "payload.bin") -> tuple[int, int]:
    """Locate a ZIP_STORED entry using EOCD + Central Directory (supports ZIP64)."""
    tail_len = min(reader.total_size, 65536 + 22)
    tail_start = reader.total_size - tail_len
    tail = reader.read_at(tail_start, tail_len)
    eocd_rel = tail.rfind(b"PK\x05\x06")
    if eocd_rel < 0 or eocd_rel + 22 > len(tail):
        raise ValueError("ZIP End-of-Central-Directory record not found")

    _, _, _, _, total_entries, cd_size, cd_offset, _ = struct.unpack_from("<IHHHHIIH", tail, eocd_rel)

    # Handle ZIP64 if sentinel values are present
    if cd_offset == 0xFFFFFFFF or cd_size == 0xFFFFFFFF or total_entries == 0xFFFF:
        loc_rel = eocd_rel - 20
        if loc_rel < 0 or tail[loc_rel : loc_rel + 4] != b"PK\x06\x07":
            raise ValueError("ZIP64 locator not found for large archive")
        _, _, z64_eocd_off, _ = struct.unpack_from("<IIQI", tail, loc_rel)
        z64 = reader.read_at(z64_eocd_off, 56)
        if z64[:4] != b"PK\x06\x06":
            raise ValueError("Invalid ZIP64 EOCD signature")
        total_entries = struct.unpack_from("<Q", z64, 32)[0]
        cd_size = struct.unpack_from("<Q", z64, 40)[0]
        cd_offset = struct.unpack_from("<Q", z64, 48)[0]

    cd = reader.read_at(cd_offset, cd_size)
    pos = 0
    for _ in range(total_entries):
        if pos + 46 > len(cd) or cd[pos : pos + 4] != b"PK\x01\x02":
            raise ValueError("Invalid Central Directory entry")
        comp_method, _, _, _, comp_size, uncomp_size, fn_len, ex_len, cm_len, _, _, _, loc_off = (
            struct.unpack_from("<HHHIIIHHHHHII", cd, pos + 10)
        )
        name = cd[pos + 46 : pos + 46 + fn_len].decode("utf-8", errors="replace")
        extra = cd[pos + 46 + fn_len : pos + 46 + fn_len + ex_len]
        pos += 46 + fn_len + ex_len + cm_len

        if name != target_name:
            continue
        if comp_method != zipfile.ZIP_STORED:
            raise ValueError(f"{target_name} uses compression method {comp_method}; expected ZIP_STORED (0)")

        # Parse ZIP64 extra field if needed
        if uncomp_size == 0xFFFFFFFF or comp_size == 0xFFFFFFFF or loc_off == 0xFFFFFFFF:
            ep = 0
            while ep + 4 <= len(extra):
                tag, sz = struct.unpack_from("<HH", extra, ep)
                ep += 4
                chunk = extra[ep : ep + sz]
                ep += sz
                if tag == 0x0001:
                    cp = 0
                    if uncomp_size == 0xFFFFFFFF:
                        uncomp_size = struct.unpack_from("<Q", chunk, cp)[0]; cp += 8
                    if comp_size == 0xFFFFFFFF:
                        comp_size = struct.unpack_from("<Q", chunk, cp)[0]; cp += 8
                    if loc_off == 0xFFFFFFFF:
                        loc_off = struct.unpack_from("<Q", chunk, cp)[0]; cp += 8
                    break

        lfh = reader.read_at(loc_off, 30)
        if lfh[:4] != b"PK\x03\x04":
            raise ValueError(f"Invalid Local File Header for {target_name} at {loc_off}")
        lfh_fn_len, lfh_ex_len = struct.unpack_from("<HH", lfh, 26)
        data_offset = loc_off + 30 + lfh_fn_len + lfh_ex_len
        return data_offset, uncomp_size

    raise FileNotFoundError(f"'{target_name}' not found inside OTA ZIP archive")


def read_zip_metadata(source: str, timeout: int = 30, session: Optional[requests.Session] = None) -> Dict[str, str]:
    """Read META-INF/com/android/metadata from a local or remote OTA ZIP via HTTP Range."""
    parsed = urlparse(source)
    if parsed.scheme in ("http", "https"):
        reader: RangeReader = HttpRangeReader(source, timeout=timeout, session=session)
    else:
        reader = LocalFileReader(source)
    try:
        tail_len = min(reader.total_size, 65536 + 22)
        tail = reader.read_at(reader.total_size - tail_len, tail_len)
        eocd_rel = tail.rfind(b"PK\x05\x06")
        if eocd_rel < 0 or eocd_rel + 22 > len(tail):
            return {}
        _, _, _, _, total_entries, cd_size, cd_offset, _ = struct.unpack_from("<IHHHHIIH", tail, eocd_rel)
        if cd_offset == 0xFFFFFFFF or cd_size == 0xFFFFFFFF or total_entries == 0xFFFF:
            loc_rel = eocd_rel - 20
            if loc_rel < 0 or tail[loc_rel : loc_rel + 4] != b"PK\x06\x07":
                return {}
            _, _, z64_off, _ = struct.unpack_from("<IIQI", tail, loc_rel)
            z64 = reader.read_at(z64_off, 56)
            total_entries = struct.unpack_from("<Q", z64, 32)[0]
            cd_size = struct.unpack_from("<Q", z64, 40)[0]
            cd_offset = struct.unpack_from("<Q", z64, 48)[0]
        cd = reader.read_at(cd_offset, cd_size)
        pos = 0
        target = "META-INF/com/android/metadata"
        for _ in range(total_entries):
            if pos + 46 > len(cd) or cd[pos : pos + 4] != b"PK\x01\x02":
                break
            comp_method, _, _, _, comp_size, uncomp_size, fn_len, ex_len, cm_len, _, _, _, loc_off = (
                struct.unpack_from("<HHHIIIHHHHHII", cd, pos + 10)
            )
            name = cd[pos + 46 : pos + 46 + fn_len].decode("utf-8", errors="replace")
            extra = cd[pos + 46 + fn_len : pos + 46 + fn_len + ex_len]
            pos += 46 + fn_len + ex_len + cm_len
            if name != target:
                continue
            if uncomp_size == 0xFFFFFFFF or comp_size == 0xFFFFFFFF or loc_off == 0xFFFFFFFF:
                ep = 0
                while ep + 4 <= len(extra):
                    tag, sz = struct.unpack_from("<HH", extra, ep)
                    chunk = extra[ep + 4 : ep + 4 + sz]
                    ep += 4 + sz
                    if tag == 0x0001:
                        cp = 0
                        if uncomp_size == 0xFFFFFFFF:
                            uncomp_size = struct.unpack_from("<Q", chunk, cp)[0]; cp += 8
                        if comp_size == 0xFFFFFFFF:
                            comp_size = struct.unpack_from("<Q", chunk, cp)[0]; cp += 8
                        if loc_off == 0xFFFFFFFF:
                            loc_off = struct.unpack_from("<Q", chunk, cp)[0]; cp += 8
                        break
            lfh = reader.read_at(loc_off, 30)
            lfn, lex = struct.unpack_from("<HH", lfh, 26)
            data = reader.read_at(loc_off + 30 + lfn + lex, comp_size)
            if comp_method == zipfile.ZIP_DEFLATED:
                data = zlib.decompress(data, -15)
            elif comp_method != zipfile.ZIP_STORED:
                raise ValueError(f"Unsupported compression {comp_method} for {target}")
            kv: Dict[str, str] = {}
            for line in data.decode("utf-8", errors="replace").splitlines():
                if "=" in line:
                    k, v = line.split("=", 1)
                    kv[k.strip()] = v.strip()
            return kv
        return {}
    finally:
        reader.close()


def open_payload_reader(source: str, timeout: int = 60) -> tuple[RangeReader, str]:
    """Open local payload.bin, local OTA .zip, or remote HTTP(S) OTA .zip URL."""
    parsed = urlparse(source)
    if parsed.scheme in ("http", "https"):
        http_reader = HttpRangeReader(source, timeout=timeout)
        if source.lower().split("?")[0].endswith(".bin"):
            return http_reader, "remote-bin"
        try:
            off, size = _find_zip_entry_offset(http_reader, "payload.bin")
        except Exception:
            http_reader.close()
            raise
        return SliceReader(http_reader, off, size), "remote-zip"

    if not os.path.isfile(source):
        raise FileNotFoundError(f"Source file not found: {source}")
    reader = LocalFileReader(source)
    magic = reader.read_at(0, 4)
    if magic == CRAU_MAGIC:
        return reader, "local-bin"
    try:
        off, size = _find_zip_entry_offset(reader, "payload.bin")
    except Exception:
        reader.close()
        raise
    return SliceReader(reader, off, size), "local-zip"


@dataclasses.dataclass
class Extent:
    start_block: int
    num_blocks: int


@dataclasses.dataclass
class InstallOperation:
    op_type: int
    data_offset: int
    data_length: int
    src_extents: List[Extent]
    src_length: int
    dst_extents: List[Extent]
    dst_length: int
    data_sha256: bytes
    src_sha256: bytes


@dataclasses.dataclass
class PartitionManifest:
    name: str
    new_size: int
    new_sha256: str
    old_size: int
    old_sha256: str
    operations: List[InstallOperation]

    @property
    def op_counts(self) -> Dict[str, int]:
        counts: Dict[str, int] = {}
        for op in self.operations:
            name = OP_NAMES.get(op.op_type, f"UNKNOWN_{op.op_type}")
            counts[name] = counts.get(name, 0) + 1
        return counts

    @property
    def extractable_standalone(self) -> bool:
        return all(op.op_type in STANDALONE_OPS for op in self.operations)

    @property
    def extractable_with_old(self) -> bool:
        return all(op.op_type in COPY_WITH_OLD_OPS for op in self.operations)

    def to_summary(self) -> Dict[str, object]:
        return {
            "name": self.name,
            "new_size": self.new_size,
            "new_sha256": self.new_sha256,
            "old_size": self.old_size,
            "old_sha256": self.old_sha256,
            "op_counts": self.op_counts,
            "extractable_standalone": self.extractable_standalone,
            "extractable_with_old": self.extractable_with_old,
        }


@dataclasses.dataclass
class PayloadManifest:
    version: int
    minor_version: int
    block_size: int
    max_timestamp: int
    data_offset: int
    partitions: List[PartitionManifest]

    @property
    def is_incremental(self) -> bool:
        if self.minor_version != 0:
            return True
        return any(not p.extractable_standalone for p in self.partitions)

    def to_summary(self) -> Dict[str, object]:
        return {
            "payload_version": self.version,
            "minor_version": self.minor_version,
            "ota_type": "INCREMENTAL" if self.is_incremental else "FULL",
            "block_size": self.block_size,
            "max_timestamp": self.max_timestamp,
            "data_offset": self.data_offset,
            "partition_count": len(self.partitions),
            "partitions": [p.to_summary() for p in self.partitions],
        }


def _parse_extent(raw: bytes) -> Extent:
    f = proto.decode_message(raw)
    return Extent(
        start_block=proto.get_varint(f, 1, 0),
        num_blocks=proto.get_varint(f, 2, 0),
    )


def _parse_part_info(raw: bytes) -> tuple[int, str]:
    if not raw:
        return 0, ""
    f = proto.decode_message(raw)
    size = proto.get_varint(f, 1, 0)
    digest = proto.get_bytes(f, 2, b"").hex()
    return size, digest


def parse_payload_manifest(reader: RangeReader) -> PayloadManifest:
    """Parse CrAU v2 header and DeltaArchiveManifest without downloading payload blobs."""
    hdr = reader.read_at(0, 24)
    if hdr[:4] != CRAU_MAGIC:
        raise ValueError(f"Invalid payload magic: {hdr[:4]!r} (expected b'CrAU')")
    version, manifest_len, sig_len = struct.unpack_from(">QQI", hdr, 4)
    if version != 2:
        raise ValueError(f"Unsupported payload format version: {version} (expected 2)")
    manifest_bytes = reader.read_at(24, manifest_len)
    data_offset = 24 + manifest_len + sig_len

    mf = proto.decode_message(manifest_bytes)
    block_size = proto.get_varint(mf, 3, 4096)
    minor_version = proto.get_varint(mf, 12, 0)
    max_timestamp = proto.to_signed64(proto.get_varint(mf, 14, 0))

    partitions: List[PartitionManifest] = []
    for p_raw in proto.get_all_bytes(mf, 13):
        pf = proto.decode_message(p_raw)
        name = proto.get_string(pf, 1, "")
        new_size, new_sha256 = _parse_part_info(proto.get_bytes(pf, 7))
        old_size, old_sha256 = _parse_part_info(proto.get_bytes(pf, 10))
        ops: List[InstallOperation] = []
        for op_raw in proto.get_all_bytes(pf, 8):
            of = proto.decode_message(op_raw)
            ops.append(
                InstallOperation(
                    op_type=proto.get_varint(of, 1, 0),
                    data_offset=proto.get_varint(of, 2, 0),
                    data_length=proto.get_varint(of, 3, 0),
                    src_extents=[_parse_extent(e) for e in proto.get_all_bytes(of, 4)],
                    src_length=proto.get_varint(of, 5, 0),
                    dst_extents=[_parse_extent(e) for e in proto.get_all_bytes(of, 6)],
                    dst_length=proto.get_varint(of, 7, 0),
                    data_sha256=proto.get_bytes(of, 8, b""),
                    src_sha256=proto.get_bytes(of, 9, b""),
                )
            )
        partitions.append(
            PartitionManifest(
                name=name,
                new_size=new_size,
                new_sha256=new_sha256,
                old_size=old_size,
                old_sha256=old_sha256,
                operations=ops,
            )
        )

    return PayloadManifest(
        version=version,
        minor_version=minor_version,
        block_size=block_size,
        max_timestamp=max_timestamp,
        data_offset=data_offset,
        partitions=partitions,
    )


def _decompress_blob(op_type: int, blob: bytes) -> bytes:
    if op_type == 0:  # REPLACE
        return blob
    if op_type == 1:  # REPLACE_BZ
        return bz2.decompress(blob)
    if op_type == 8:  # REPLACE_XZ
        return lzma.decompress(blob)
    if op_type == 14:  # REPLACE_ZSTD
        if _stdlib_zstd is None:
            raise RuntimeError("REPLACE_ZSTD requires Python 3.14+ or payload-dumper-go")
        return _stdlib_zstd.decompress(blob)
    raise ValueError(f"Unexpected compressed op_type={op_type}")


def _write_extents(fh, data: bytes, extents: Sequence[Extent], block_size: int) -> None:
    pos = 0
    for ext in extents:
        chunk_len = ext.num_blocks * block_size
        chunk = data[pos : pos + chunk_len]
        if len(chunk) < chunk_len:
            chunk += b"\x00" * (chunk_len - len(chunk))
        fh.seek(ext.start_block * block_size)
        fh.write(chunk)
        pos += chunk_len


def _file_sha256(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def _read_src_extents(old_fh, extents: Sequence[Extent], block_size: int) -> bytes:
    buf = bytearray()
    for ext in extents:
        old_fh.seek(ext.start_block * block_size)
        buf.extend(old_fh.read(ext.num_blocks * block_size))
    return bytes(buf)


def extract_partitions(
    source: str,
    out_dir: str,
    partition_names: Sequence[str],
    old_dir: Optional[str] = None,
    timeout: int = 60,
    on_status: Optional[Callable[[str], None]] = None,
) -> Dict[str, Dict[str, object]]:
    """Extract & strictly SHA-256 verify selected partitions from a payload/zip/URL.

    Supports standalone ops AND incremental SOURCE_COPY / BSDIFF / SOURCE_BSDIFF /
    BROTLI_BSDIFF when `old_dir` holds the verified base `<partition>.img`.
    """
    os.makedirs(out_dir, exist_ok=True)
    reader, src_kind = open_payload_reader(source, timeout=timeout)
    try:
        manifest = parse_payload_manifest(reader)
        by_name = {p.name: p for p in manifest.partitions}
        results: Dict[str, Dict[str, object]] = {}

        for name in partition_names:
            part = by_name.get(name)
            if part is None:
                available = ", ".join(p.name for p in manifest.partitions)
                raise KeyError(f"Partition '{name}' not found. Available: {available}")

            if not part.extractable_standalone:
                if not old_dir:
                    raise RuntimeError(
                        f"Partition '{name}' uses incremental operations {part.op_counts}. "
                        f"Provide matching base image via --old or use extract_partition_chain()."
                    )
                if not part.extractable_with_old:
                    raise RuntimeError(
                        f"Partition '{name}' contains unsupported binary diff ops {part.op_counts}."
                    )

            old_path = os.path.join(old_dir, f"{name}.img") if old_dir else ""
            old_fh = None
            needs_old = any(op.op_type in ({4} | DIFF_OPS) for op in part.operations)
            if needs_old:
                if not old_path or not os.path.isfile(old_path):
                    raise FileNotFoundError(f"Base image missing for incremental op: {old_path}")
                if part.old_sha256:
                    actual_old = _file_sha256(old_path)
                    if actual_old != part.old_sha256:
                        raise ValueError(
                            f"Base image SHA-256 mismatch for {old_path}: "
                            f"expected {part.old_sha256}, got {actual_old}"
                        )
                old_fh = open(old_path, "rb")

            tmp_path = os.path.join(out_dir, f"{name}.img.part")
            final_path = os.path.join(out_dir, f"{name}.img")
            try:
                with open(tmp_path, "wb") as out_fh:
                    for idx, op in enumerate(part.operations):
                        if on_status:
                            on_status(f"{name}.img ({idx + 1}/{len(part.operations)}) {OP_NAMES.get(op.op_type, op.op_type)}")
                        if op.op_type in (6, 7):  # ZERO / DISCARD
                            for ext in op.dst_extents:
                                out_fh.seek(ext.start_block * manifest.block_size)
                                out_fh.write(b"\x00" * (ext.num_blocks * manifest.block_size))
                        elif op.op_type == 4:  # SOURCE_COPY
                            assert old_fh is not None
                            src_bytes = _read_src_extents(old_fh, op.src_extents, manifest.block_size)
                            if op.src_sha256:
                                got_src = hashlib.sha256(src_bytes).digest()
                                if got_src != op.src_sha256:
                                    raise ValueError(
                                        f"SOURCE_COPY src_sha256 mismatch in {name}: "
                                        f"expected {op.src_sha256.hex()}, got {got_src.hex()}"
                                    )
                            _write_extents(out_fh, src_bytes, op.dst_extents, manifest.block_size)
                        elif op.op_type in DIFF_OPS:  # BSDIFF / SOURCE_BSDIFF / BROTLI_BSDIFF
                            assert old_fh is not None
                            src_bytes = _read_src_extents(old_fh, op.src_extents, manifest.block_size)
                            if op.src_sha256:
                                got_src = hashlib.sha256(src_bytes).digest()
                                if got_src != op.src_sha256:
                                    raise ValueError(
                                        f"{OP_NAMES.get(op.op_type)} src_sha256 mismatch in {name}: "
                                        f"expected {op.src_sha256.hex()}, got {got_src.hex()}"
                                    )
                            blob = reader.read_at(manifest.data_offset + op.data_offset, op.data_length)
                            if op.data_sha256:
                                got_blob = hashlib.sha256(blob).digest()
                                if got_blob != op.data_sha256:
                                    raise ValueError(
                                        f"Corrupt blob in {name} (op {OP_NAMES.get(op.op_type)}): "
                                        f"expected {op.data_sha256.hex()}, got {got_blob.hex()}"
                                    )
                            patched = bsdiff.apply_bsdiff(src_bytes, blob)
                            _write_extents(out_fh, patched, op.dst_extents, manifest.block_size)
                        else:
                            blob = reader.read_at(manifest.data_offset + op.data_offset, op.data_length)
                            if op.data_sha256:
                                got_blob = hashlib.sha256(blob).digest()
                                if got_blob != op.data_sha256:
                                    raise ValueError(
                                        f"Corrupt blob in {name} (op {OP_NAMES.get(op.op_type, op.op_type)}): "
                                        f"expected {op.data_sha256.hex()}, got {got_blob.hex()}"
                                    )
                            raw = _decompress_blob(op.op_type, blob)
                            _write_extents(out_fh, raw, op.dst_extents, manifest.block_size)

                    if part.new_size:
                        out_fh.truncate(part.new_size)

                actual_size = os.path.getsize(tmp_path)
                if part.new_size and actual_size != part.new_size:
                    raise ValueError(
                        f"Size mismatch for {name}.img: expected {part.new_size}, got {actual_size}"
                    )

                actual_sha256 = _file_sha256(tmp_path)
                if part.new_sha256 and actual_sha256 != part.new_sha256:
                    raise ValueError(
                        f"SHA-256 verification FAILED for {name}.img: "
                        f"expected {part.new_sha256}, got {actual_sha256}"
                    )

                os.replace(tmp_path, final_path)
                with open(f"{final_path}.sha256", "w", encoding="utf-8") as sf:
                    sf.write(f"{actual_sha256}  {name}.img\n")

                results[name] = {
                    "path": final_path,
                    "size": actual_size,
                    "sha256": actual_sha256,
                    "verified_against_manifest": bool(part.new_sha256),
                    "source_kind": src_kind,
                }
            except Exception:
                if os.path.exists(tmp_path):
                    os.remove(tmp_path)
                raise
            finally:
                if old_fh is not None:
                    old_fh.close()

        meta_path = os.path.join(out_dir, "metadata.json")
        with open(meta_path, "w", encoding="utf-8") as mf:
            json.dump(
                {
                    "source_kind": src_kind,
                    "ota_type": "INCREMENTAL" if manifest.is_incremental else "FULL",
                    "minor_version": manifest.minor_version,
                    "partitions": results,
                },
                mf,
                indent=2,
            )
        return results
    finally:
        reader.close()


def extract_partition_chain(
    sources: Sequence[str],
    out_dir: str,
    partition_names: Sequence[str],
    timeout: int = 60,
    on_status: Optional[Callable[[str], None]] = None,
) -> Dict[str, Dict[str, object]]:
    """Extract latest verified images by chaining [Base FULL, Delta 1, Delta 2, ...]."""
    import shutil
    import tempfile

    if not sources:
        raise ValueError("sources must contain at least one OTA URL or path")
    if len(sources) == 1:
        return extract_partitions(sources[0], out_dir, partition_names, timeout=timeout, on_status=on_status)

    os.makedirs(out_dir, exist_ok=True)
    stage_dirs: List[str] = []
    try:
        prev_dir: Optional[str] = None
        last_results: Dict[str, Dict[str, object]] = {}
        for idx, src in enumerate(sources):
            is_last = idx == len(sources) - 1
            stage_out = out_dir if is_last else tempfile.mkdtemp(prefix=f"ota_hop{idx}_")
            if not is_last:
                stage_dirs.append(stage_out)
            if on_status:
                on_status(f"Hop {idx}/{len(sources) - 1}: {'Base FULL' if idx == 0 else f'Delta {idx}'}")
            last_results = extract_partitions(
                src,
                stage_out,
                partition_names,
                old_dir=prev_dir,
                timeout=timeout,
                on_status=on_status,
            )
            if prev_dir and prev_dir in stage_dirs:
                shutil.rmtree(prev_dir, ignore_errors=True)
            prev_dir = stage_out
        return last_results
    finally:
        for d in stage_dirs:
            shutil.rmtree(d, ignore_errors=True)
