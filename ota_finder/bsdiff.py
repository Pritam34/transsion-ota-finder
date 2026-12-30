"""Pure-Python BSDF2 & BSDIFF40 patcher for Android payload.bin *DIFF ops.

Supports:
  - BSDF2 (AOSP bsdiff v2): independent compression per stream (ctrl/diff/extra)
      0 = uncompressed, 1 = bzip2, 2 = brotli
  - BSDIFF40 (legacy bsdiff v1): bzip2 for ctrl/diff/extra

Brotli decoding uses the `brotli` Python package when installed, otherwise falls
back to the system `libbrotlidec.so.1` via ctypes (zero external pip installs).
"""

from __future__ import annotations

import bz2
import ctypes
import ctypes.util
import struct
from typing import Optional

try:
    import brotli as _py_brotli  # type: ignore
except ImportError:
    _py_brotli = None

_brotli_lib: Optional[ctypes.CDLL] = None
_brotli_checked = False


def _load_brotli_lib() -> Optional[ctypes.CDLL]:
    global _brotli_lib, _brotli_checked
    if _brotli_checked:
        return _brotli_lib
    _brotli_checked = True
    for candidate in ("libbrotlidec.so.1", "libbrotlidec.so", ctypes.util.find_library("brotlidec")):
        if not candidate:
            continue
        try:
            lib = ctypes.CDLL(candidate)
            if not hasattr(lib, "BrotliDecoderCreateInstance"):
                continue
            lib.BrotliDecoderCreateInstance.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_void_p]
            lib.BrotliDecoderCreateInstance.restype = ctypes.c_void_p
            lib.BrotliDecoderDestroyInstance.argtypes = [ctypes.c_void_p]
            lib.BrotliDecoderDestroyInstance.restype = None
            lib.BrotliDecoderDecompressStream.argtypes = [
                ctypes.c_void_p,
                ctypes.POINTER(ctypes.c_size_t),
                ctypes.POINTER(ctypes.c_char_p),
                ctypes.POINTER(ctypes.c_size_t),
                ctypes.POINTER(ctypes.c_char_p),
                ctypes.POINTER(ctypes.c_size_t),
            ]
            lib.BrotliDecoderDecompressStream.restype = ctypes.c_int
            _brotli_lib = lib
            break
        except OSError:
            continue
    return _brotli_lib


def brotli_decompress(data: bytes) -> bytes:
    """Decompress a Brotli byte stream using `brotli` module or libbrotlidec."""
    if not data:
        return b""
    if _py_brotli is not None:
        return _py_brotli.decompress(data)

    lib = _load_brotli_lib()
    if lib is None:
        raise RuntimeError(
            "BROTLI_BSDIFF requires either the 'brotli' Python package or system libbrotlidec.so.1"
        )

    state = lib.BrotliDecoderCreateInstance(None, None, None)
    if not state:
        raise RuntimeError("BrotliDecoderCreateInstance failed")
    try:
        src_buf = ctypes.create_string_buffer(data, len(data))
        next_in = ctypes.c_char_p(ctypes.cast(src_buf, ctypes.c_void_p).value)
        avail_in = ctypes.c_size_t(len(data))
        out_chunks = []
        chunk_size = max(65536, min(4 * 1024 * 1024, len(data) * 4))
        dst_buf = ctypes.create_string_buffer(chunk_size)
        total_out = ctypes.c_size_t(0)
        # BrotliDecoderResult: 0=ERROR, 1=SUCCESS, 2=NEEDS_MORE_INPUT, 3=NEEDS_MORE_OUTPUT
        while True:
            avail_out = ctypes.c_size_t(chunk_size)
            next_out = ctypes.c_char_p(ctypes.cast(dst_buf, ctypes.c_void_p).value)
            res = lib.BrotliDecoderDecompressStream(
                state,
                ctypes.byref(avail_in),
                ctypes.byref(next_in),
                ctypes.byref(avail_out),
                ctypes.byref(next_out),
                ctypes.byref(total_out),
            )
            produced = chunk_size - avail_out.value
            if produced:
                out_chunks.append(dst_buf.raw[:produced])
            if res == 1:
                return b"".join(out_chunks)
            if res == 3:
                continue
            if res == 2:
                raise ValueError("Truncated Brotli stream inside BSDF2 patch")
            raise ValueError("Corrupt Brotli stream inside BSDF2 patch")
    finally:
        lib.BrotliDecoderDestroyInstance(state)


def _decode_stream(comp_type: int, data: bytes) -> bytes:
    if comp_type == 0:
        return data
    if comp_type == 1:
        return bz2.decompress(data)
    if comp_type == 2:
        return brotli_decompress(data)
    raise ValueError(f"Unsupported BSDF2 stream compression type: {comp_type}")


def _offtin(buf: bytes, offset: int) -> int:
    y = struct.unpack_from("<Q", buf, offset)[0]
    if y & (1 << 63):
        return -(y & ((1 << 63) - 1))
    return y


def apply_bsdiff(old_data: bytes, patch: bytes) -> bytes:
    """Apply a BSDF2 or BSDIFF40 patch onto old_data and return the patched bytes."""
    if len(patch) < 32:
        raise ValueError(f"BSDF patch too short ({len(patch)} bytes)")

    magic = patch[:8]
    if magic[:5] == b"BSDF2":
        ctrl_comp, diff_comp, extra_comp = magic[5], magic[6], magic[7]
    elif magic == b"BSDIFF40":
        ctrl_comp = diff_comp = extra_comp = 1
    else:
        raise ValueError(f"Unsupported bsdiff magic: {magic!r}")

    ctrl_len = _offtin(patch, 8)
    diff_len = _offtin(patch, 16)
    new_size = _offtin(patch, 24)
    if ctrl_len < 0 or diff_len < 0 or new_size < 0:
        raise ValueError(f"Invalid negative BSDF header values: ctrl={ctrl_len} diff={diff_len} new={new_size}")

    pos = 32
    if pos + ctrl_len + diff_len > len(patch):
        raise ValueError("BSDF patch truncated before end of diff stream")

    ctrl = _decode_stream(ctrl_comp, patch[pos : pos + ctrl_len])
    pos += ctrl_len
    diff = _decode_stream(diff_comp, patch[pos : pos + diff_len])
    pos += diff_len
    extra = _decode_stream(extra_comp, patch[pos:])

    out = bytearray(new_size)
    old_pos = 0
    new_pos = 0
    ctrl_pos = 0
    diff_pos = 0
    extra_pos = 0
    old_len = len(old_data)

    while new_pos < new_size:
        if ctrl_pos + 24 > len(ctrl):
            raise ValueError("Corrupt BSDF control stream (unexpected EOF)")
        add_len = _offtin(ctrl, ctrl_pos)
        copy_len = _offtin(ctrl, ctrl_pos + 8)
        seek_len = _offtin(ctrl, ctrl_pos + 16)
        ctrl_pos += 24

        if add_len < 0 or copy_len < 0 or new_pos + add_len > new_size:
            raise ValueError("Corrupt BSDF control tuple (bounds exceeded)")
        if diff_pos + add_len > len(diff):
            raise ValueError("Corrupt BSDF diff stream (unexpected EOF)")

        if add_len:
            d_slice = diff[diff_pos : diff_pos + add_len]
            if 0 <= old_pos and old_pos + add_len <= old_len:
                o_slice = old_data[old_pos : old_pos + add_len]
                out[new_pos : new_pos + add_len] = bytes((a + b) & 0xFF for a, b in zip(d_slice, o_slice))
            else:
                for i in range(add_len):
                    op = old_pos + i
                    ov = old_data[op] if 0 <= op < old_len else 0
                    out[new_pos + i] = (d_slice[i] + ov) & 0xFF
            new_pos += add_len
            old_pos += add_len
            diff_pos += add_len

        if new_pos + copy_len > new_size or extra_pos + copy_len > len(extra):
            raise ValueError("Corrupt BSDF extra stream (bounds exceeded)")

        if copy_len:
            out[new_pos : new_pos + copy_len] = extra[extra_pos : extra_pos + copy_len]
            new_pos += copy_len
            extra_pos += copy_len

        old_pos += seek_len

    return bytes(out)
