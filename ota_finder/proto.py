"""Minimal, zero-dependency Protobuf wire-format encoder & decoder.

Supports varint (0), 64-bit fixed (1), length-delimited (2), and 32-bit fixed (5).
"""

from __future__ import annotations

import struct
from typing import Dict, List, Tuple

WIRE_VARINT = 0
WIRE_FIXED64 = 1
WIRE_BYTES = 2
WIRE_FIXED32 = 5

FieldValue = int | bytes
DecodedFields = Dict[int, List[Tuple[int, FieldValue]]]


def encode_varint(value: int) -> bytes:
    """Encode an unsigned (or two's-complement 64-bit negative) integer as varint."""
    if value < 0:
        value &= (1 << 64) - 1
    out = bytearray()
    while True:
        byte = value & 0x7F
        value >>= 7
        if value:
            out.append(byte | 0x80)
        else:
            out.append(byte)
            return bytes(out)


def decode_varint(buf: bytes | memoryview, pos: int) -> Tuple[int, int]:
    """Decode a varint starting at pos; returns (value, new_pos)."""
    result = 0
    shift = 0
    limit = len(buf)
    while True:
        if pos >= limit:
            raise ValueError("Truncated varint in protobuf stream")
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if not (b & 0x80):
            return result, pos
        shift += 7
        if shift > 70:
            raise ValueError("Varint exceeds 10 bytes")


def encode_tag(field_no: int, wire_type: int) -> bytes:
    return encode_varint((field_no << 3) | wire_type)


def encode_varint_field(field_no: int, value: int, omit_zero: bool = True) -> bytes:
    if omit_zero and value == 0:
        return b""
    return encode_tag(field_no, WIRE_VARINT) + encode_varint(value)


def encode_bool_field(field_no: int, value: bool, omit_false: bool = True) -> bytes:
    if omit_false and not value:
        return b""
    return encode_tag(field_no, WIRE_VARINT) + (b"\x01" if value else b"\x00")


def encode_fixed64_field(field_no: int, value: int, omit_zero: bool = True) -> bytes:
    if omit_zero and value == 0:
        return b""
    return encode_tag(field_no, WIRE_FIXED64) + struct.pack("<Q", value & ((1 << 64) - 1))


def encode_bytes_field(field_no: int, data: bytes, omit_empty: bool = True) -> bytes:
    if omit_empty and not data:
        return b""
    return encode_tag(field_no, WIRE_BYTES) + encode_varint(len(data)) + data


def encode_string_field(field_no: int, value: str, omit_empty: bool = True) -> bytes:
    if omit_empty and not value:
        return b""
    return encode_bytes_field(field_no, value.encode("utf-8"), omit_empty=False)


def encode_message_field(field_no: int, msg_bytes: bytes, omit_empty: bool = False) -> bytes:
    if omit_empty and not msg_bytes:
        return b""
    return encode_bytes_field(field_no, msg_bytes, omit_empty=False)


def decode_message(data: bytes | memoryview) -> DecodedFields:
    """Decode a protobuf message into {field_number: [(wire_type, value), ...]}."""
    fields: DecodedFields = {}
    pos = 0
    end = len(data)
    while pos < end:
        tag, pos = decode_varint(data, pos)
        field_no = tag >> 3
        wire_type = tag & 0x07
        if field_no == 0:
            raise ValueError(f"Invalid protobuf field number 0 at offset {pos}")
        if wire_type == WIRE_VARINT:
            val, pos = decode_varint(data, pos)
        elif wire_type == WIRE_FIXED64:
            if pos + 8 > end:
                raise ValueError("Truncated fixed64 in protobuf stream")
            val = struct.unpack_from("<Q", data, pos)[0]
            pos += 8
        elif wire_type == WIRE_BYTES:
            length, pos = decode_varint(data, pos)
            if pos + length > end:
                raise ValueError("Truncated length-delimited field in protobuf stream")
            val = bytes(data[pos : pos + length])
            pos += length
        elif wire_type == WIRE_FIXED32:
            if pos + 4 > end:
                raise ValueError("Truncated fixed32 in protobuf stream")
            val = struct.unpack_from("<I", data, pos)[0]
            pos += 4
        else:
            raise ValueError(f"Unsupported protobuf wire type {wire_type} at field {field_no}")
        fields.setdefault(field_no, []).append((wire_type, val))
    return fields


def get_varint(fields: DecodedFields, field_no: int, default: int = 0) -> int:
    entries = fields.get(field_no)
    if not entries:
        return default
    for wt, val in reversed(entries):
        if wt == WIRE_VARINT and isinstance(val, int):
            return val
    return default


def get_fixed64(fields: DecodedFields, field_no: int, default: int = 0) -> int:
    entries = fields.get(field_no)
    if not entries:
        return default
    for wt, val in reversed(entries):
        if wt == WIRE_FIXED64 and isinstance(val, int):
            return val
    return default


def get_bytes(fields: DecodedFields, field_no: int, default: bytes = b"") -> bytes:
    entries = fields.get(field_no)
    if not entries:
        return default
    for wt, val in reversed(entries):
        if wt == WIRE_BYTES and isinstance(val, bytes):
            return val
    return default


def get_all_bytes(fields: DecodedFields, field_no: int) -> List[bytes]:
    return [
        val
        for wt, val in fields.get(field_no, [])
        if wt == WIRE_BYTES and isinstance(val, bytes)
    ]


def get_string(fields: DecodedFields, field_no: int, default: str = "") -> str:
    raw = get_bytes(fields, field_no, b"")
    if not raw:
        return default
    return raw.decode("utf-8", errors="replace")


def to_signed64(val: int) -> int:
    val &= (1 << 64) - 1
    if val >= (1 << 63):
        return val - (1 << 64)
    return val
