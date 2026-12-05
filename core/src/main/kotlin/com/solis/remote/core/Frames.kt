package com.solis.remote.core

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/**
 * Both Android TV Remote v2 channels (pairing on 6467, commands on 6466) carry protobuf
 * messages prefixed with their length as a varint.
 */
object Frames {
    /** Real messages are well under 1 KB except voice payloads (≤ 20 KB). */
    const val MAX_FRAME_BYTES = 256 * 1024

    /** Writes prefix and payload in one call so they travel in a single TLS record. */
    fun write(out: OutputStream, payload: ByteArray) {
        val prefix = ProtoWriter.encodeVarint(payload.size.toLong())
        val frame = ByteArray(prefix.size + payload.size)
        System.arraycopy(prefix, 0, frame, 0, prefix.size)
        System.arraycopy(payload, 0, frame, prefix.size, payload.size)
        out.write(frame)
        out.flush()
    }

    /**
     * Reads one frame. Returns null when the stream ends cleanly between frames;
     * throws [EOFException] when it ends inside a frame.
     */
    fun read(input: InputStream): ByteArray? {
        var length = 0L
        var shift = 0
        var first = true
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (first) return null
                throw EOFException("Stream ended inside a frame length")
            }
            first = false
            length = length or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift > 28) throw ProtoException("Frame length varint too long")
        }
        if (length > MAX_FRAME_BYTES) throw ProtoException("Frame of $length bytes exceeds limit")
        val payload = ByteArray(length.toInt())
        var read = 0
        while (read < payload.size) {
            val n = input.read(payload, read, payload.size - read)
            if (n < 0) throw EOFException("Stream ended inside a frame")
            read += n
        }
        return payload
    }
}
