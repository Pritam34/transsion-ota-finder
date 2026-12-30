package io.github.transsionota.finder.core

import java.io.ByteArrayOutputStream

/**
 * Zero-dependency Protobuf wire-format encoder/decoder.
 * Direct Kotlin port of ota_finder/proto.py.
 */
object ProtoWire {

    const val WIRE_VARINT = 0
    const val WIRE_64BIT = 1
    const val WIRE_BYTES = 2
    const val WIRE_32BIT = 5

    fun encodeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            val bits = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v != 0L) {
                out.write(bits or 0x80)
            } else {
                out.write(bits)
                break
            }
        }
    }

    private fun encodeTag(out: ByteArrayOutputStream, fieldNumber: Int, wireType: Int) {
        encodeVarint(out, ((fieldNumber shl 3) or wireType).toLong() and 0xFFFFFFFFL)
    }

    fun writeVarintField(out: ByteArrayOutputStream, fieldNumber: Int, value: Long, omitZero: Boolean = true) {
        if (omitZero && value == 0L) return
        encodeTag(out, fieldNumber, WIRE_VARINT)
        encodeVarint(out, value)
    }

    fun writeBoolField(out: ByteArrayOutputStream, fieldNumber: Int, value: Boolean, omitFalse: Boolean = true) {
        if (omitFalse && !value) return
        writeVarintField(out, fieldNumber, if (value) 1L else 0L, omitZero = false)
    }

    fun writeFixed64Field(out: ByteArrayOutputStream, fieldNumber: Int, value: Long, omitZero: Boolean = true) {
        if (omitZero && value == 0L) return
        encodeTag(out, fieldNumber, WIRE_64BIT)
        for (i in 0 until 8) {
            out.write(((value ushr (i * 8)) and 0xFFL).toInt())
        }
    }

    fun writeBytesField(out: ByteArrayOutputStream, fieldNumber: Int, value: ByteArray, omitEmpty: Boolean = true) {
        if (omitEmpty && value.isEmpty()) return
        encodeTag(out, fieldNumber, WIRE_BYTES)
        encodeVarint(out, value.size.toLong())
        out.write(value)
    }

    fun writeStringField(out: ByteArrayOutputStream, fieldNumber: Int, value: String, omitEmpty: Boolean = true) {
        if (omitEmpty && value.isEmpty()) return
        writeBytesField(out, fieldNumber, value.toByteArray(Charsets.UTF_8), omitEmpty = false)
    }

    fun writeMessageField(out: ByteArrayOutputStream, fieldNumber: Int, messageBytes: ByteArray) {
        writeBytesField(out, fieldNumber, messageBytes, omitEmpty = true)
    }

    class DecodedField(val wireType: Int, val varint: Long = 0L, val bytes: ByteArray = EMPTY_BYTES)

    private val EMPTY_BYTES = ByteArray(0)

    private fun decodeVarint(data: ByteArray, start: Int, end: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var pos = start
        while (pos < end) {
            val b = data[pos].toInt() and 0xFF
            pos++
            result = result or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) {
                return result to pos
            }
            shift += 7
            if (shift > 63) {
                throw IllegalArgumentException("Protobuf varint overflow")
            }
        }
        throw IllegalArgumentException("Truncated protobuf varint")
    }

    fun decodeMessage(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Map<Int, List<DecodedField>> {
        val fields = HashMap<Int, MutableList<DecodedField>>()
        val end = offset + length
        var pos = offset
        while (pos < end) {
            val (tag, nextPos) = decodeVarint(data, pos, end)
            pos = nextPos
            val fieldNum = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            if (fieldNum == 0) {
                throw IllegalArgumentException("Invalid protobuf field number 0")
            }
            val field = when (wireType) {
                WIRE_VARINT -> {
                    val (v, np) = decodeVarint(data, pos, end)
                    pos = np
                    DecodedField(wireType, varint = v)
                }
                WIRE_64BIT -> {
                    if (pos + 8 > end) throw IllegalArgumentException("Truncated fixed64")
                    var v = 0L
                    for (i in 0 until 8) {
                        v = v or ((data[pos + i].toLong() and 0xFFL) shl (i * 8))
                    }
                    val slice = data.copyOfRange(pos, pos + 8)
                    pos += 8
                    DecodedField(wireType, varint = v, bytes = slice)
                }
                WIRE_BYTES -> {
                    val (lenLong, np) = decodeVarint(data, pos, end)
                    val len = lenLong.toInt()
                    if (len < 0 || np + len > end) throw IllegalArgumentException("Truncated bytes field")
                    val slice = data.copyOfRange(np, np + len)
                    pos = np + len
                    DecodedField(wireType, bytes = slice)
                }
                WIRE_32BIT -> {
                    if (pos + 4 > end) throw IllegalArgumentException("Truncated fixed32")
                    var v = 0L
                    for (i in 0 until 4) {
                        v = v or ((data[pos + i].toLong() and 0xFFL) shl (i * 8))
                    }
                    val slice = data.copyOfRange(pos, pos + 4)
                    pos += 4
                    DecodedField(wireType, varint = v, bytes = slice)
                }
                else -> throw IllegalArgumentException("Unsupported protobuf wire type: $wireType")
            }
            fields.getOrPut(fieldNum) { ArrayList(2) }.add(field)
        }
        return fields
    }

    fun getVarint(fields: Map<Int, List<DecodedField>>, fieldNum: Int, default: Long = 0L): Long =
        fields[fieldNum]?.lastOrNull()?.varint ?: default

    fun getFixed64(fields: Map<Int, List<DecodedField>>, fieldNum: Int, default: Long = 0L): Long =
        fields[fieldNum]?.lastOrNull()?.varint ?: default

    fun getBytes(fields: Map<Int, List<DecodedField>>, fieldNum: Int): ByteArray =
        fields[fieldNum]?.lastOrNull()?.bytes ?: EMPTY_BYTES

    fun getAllBytes(fields: Map<Int, List<DecodedField>>, fieldNum: Int): List<ByteArray> =
        fields[fieldNum]?.map { it.bytes } ?: emptyList()

    fun getString(fields: Map<Int, List<DecodedField>>, fieldNum: Int, default: String = ""): String {
        val f = fields[fieldNum]?.lastOrNull() ?: return default
        return String(f.bytes, Charsets.UTF_8)
    }
}
