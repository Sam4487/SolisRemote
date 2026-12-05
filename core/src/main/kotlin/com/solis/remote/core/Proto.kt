package com.solis.remote.core

import java.io.ByteArrayOutputStream

/** Raised when bytes received from the network are not a valid protobuf message. */
class ProtoException(message: String) : Exception(message)

/**
 * Minimal protobuf encoder covering the wire types used by the Android TV Remote v2
 * protocol (varint and length-delimited). Hand-written so the app needs no protobuf runtime.
 */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun varint(field: Int, value: Long): ProtoWriter {
        tag(field, WIRE_VARINT)
        writeRawVarint(out, value)
        return this
    }

    fun int32(field: Int, value: Int): ProtoWriter = varint(field, value.toLong())

    /** proto3 style: omit the field when it holds the default value. */
    fun int32IfNonZero(field: Int, value: Int): ProtoWriter =
        if (value != 0) int32(field, value) else this

    fun bool(field: Int, value: Boolean): ProtoWriter = varint(field, if (value) 1 else 0)

    fun bytes(field: Int, value: ByteArray): ProtoWriter {
        tag(field, WIRE_LENGTH_DELIMITED)
        writeRawVarint(out, value.size.toLong())
        out.write(value)
        return this
    }

    fun string(field: Int, value: String): ProtoWriter = bytes(field, value.toByteArray(Charsets.UTF_8))

    fun stringIfNotEmpty(field: Int, value: String): ProtoWriter =
        if (value.isNotEmpty()) string(field, value) else this

    /** Writes a nested message. An empty nested message is still written, which marks presence. */
    fun message(field: Int, block: ProtoWriter.() -> Unit): ProtoWriter =
        bytes(field, ProtoWriter().apply(block).toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wireType: Int) {
        require(field > 0) { "Field numbers start at 1" }
        writeRawVarint(out, ((field shl 3) or wireType).toLong())
    }

    companion object {
        const val WIRE_VARINT = 0
        const val WIRE_FIXED64 = 1
        const val WIRE_LENGTH_DELIMITED = 2
        const val WIRE_FIXED32 = 5

        fun writeRawVarint(out: ByteArrayOutputStream, value: Long) {
            var v = value
            while (true) {
                if (v and 0x7FL.inv() == 0L) {
                    out.write(v.toInt())
                    return
                }
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
        }

        fun encodeVarint(value: Long): ByteArray =
            ByteArrayOutputStream().also { writeRawVarint(it, value) }.toByteArray()
    }
}

/**
 * Parsed protobuf message: every field number maps to the values seen for it, in order.
 * Unknown fields are kept, so newer firmware adding fields does not break parsing.
 */
class ProtoMessage private constructor(private val fields: Map<Int, List<Any>>) {

    fun has(field: Int): Boolean = fields.containsKey(field)

    fun long(field: Int, default: Long = 0): Long = (fields[field]?.lastOrNull() as? Long) ?: default

    fun int(field: Int, default: Int = 0): Int = long(field, default.toLong()).toInt()

    fun bool(field: Int): Boolean = long(field) != 0L

    fun bytes(field: Int): ByteArray? = fields[field]?.lastOrNull() as? ByteArray

    fun string(field: Int, default: String = ""): String =
        bytes(field)?.toString(Charsets.UTF_8) ?: default

    fun message(field: Int): ProtoMessage? = bytes(field)?.let { parse(it) }

    fun messages(field: Int): List<ProtoMessage> =
        fields[field].orEmpty().filterIsInstance<ByteArray>().map { parse(it) }

    fun fieldNumbers(): Set<Int> = fields.keys

    companion object {
        fun parse(data: ByteArray): ProtoMessage {
            val result = LinkedHashMap<Int, MutableList<Any>>()
            var pos = 0
            fun readVarint(): Long {
                var shift = 0
                var value = 0L
                while (true) {
                    if (pos >= data.size) throw ProtoException("Truncated varint")
                    if (shift >= 64) throw ProtoException("Varint too long")
                    val b = data[pos++].toInt() and 0xFF
                    value = value or ((b and 0x7F).toLong() shl shift)
                    if (b and 0x80 == 0) return value
                    shift += 7
                }
            }
            while (pos < data.size) {
                val key = readVarint()
                val field = (key ushr 3).toInt()
                val wire = (key and 7).toInt()
                if (field <= 0) throw ProtoException("Invalid field number $field")
                val value: Any = when (wire) {
                    ProtoWriter.WIRE_VARINT -> readVarint()
                    ProtoWriter.WIRE_FIXED64 -> {
                        if (pos + 8 > data.size) throw ProtoException("Truncated fixed64")
                        var v = 0L
                        for (i in 0 until 8) v = v or ((data[pos + i].toLong() and 0xFF) shl (8 * i))
                        pos += 8
                        v
                    }
                    ProtoWriter.WIRE_LENGTH_DELIMITED -> {
                        val len = readVarint()
                        if (len < 0 || len > data.size - pos) throw ProtoException("Bad length $len")
                        val bytes = data.copyOfRange(pos, pos + len.toInt())
                        pos += len.toInt()
                        bytes
                    }
                    ProtoWriter.WIRE_FIXED32 -> {
                        if (pos + 4 > data.size) throw ProtoException("Truncated fixed32")
                        var v = 0L
                        for (i in 0 until 4) v = v or ((data[pos + i].toLong() and 0xFF) shl (8 * i))
                        pos += 4
                        v
                    }
                    else -> throw ProtoException("Unsupported wire type $wire")
                }
                result.getOrPut(field) { ArrayList() }.add(value)
            }
            return ProtoMessage(result)
        }
    }
}
