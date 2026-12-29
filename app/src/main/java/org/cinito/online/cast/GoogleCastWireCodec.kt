package org.cinito.online.cast

import java.io.ByteArrayOutputStream

data class CastWireMessage(
    val protocolVersion: Int = 0,
    val sourceId: String,
    val destinationId: String,
    val namespace: String,
    val payloadType: Int = 0, // 0 = STRING, 1 = BINARY
    val payloadUtf8: String? = null,
)

/**
 * Minimal pure-Kotlin Google Cast V2 Protobuf varint wire encoder / decoder.
 */
object GoogleCastWireCodec {
    fun encodeCastMessage(msg: CastWireMessage): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 1, msg.protocolVersion.toLong())
        writeStringField(out, 2, msg.sourceId)
        writeStringField(out, 3, msg.destinationId)
        writeStringField(out, 4, msg.namespace)
        writeVarintField(out, 5, msg.payloadType.toLong())
        msg.payloadUtf8?.let { writeStringField(out, 6, it) }
        val payload = out.toByteArray()
        val len = payload.size
        return byteArrayOf(
            ((len ushr 24) and 0xFF).toByte(),
            ((len ushr 16) and 0xFF).toByte(),
            ((len ushr 8) and 0xFF).toByte(),
            (len and 0xFF).toByte(),
        ) + payload
    }

    fun decodeCastMessage(payload: ByteArray): CastWireMessage {
        var idx = 0
        var protocolVersion = 0
        var sourceId = ""
        var destinationId = ""
        var namespace = ""
        var payloadType = 0
        var payloadUtf8: String? = null

        while (idx < payload.size) {
            val (tag, nextIdx) = readVarint(payload, idx)
            idx = nextIdx
            val fieldNum = (tag ushr 3).toInt()
            val wireType = (tag and 0x7).toInt()
            when (wireType) {
                0 -> {
                    val (v, after) = readVarint(payload, idx)
                    idx = after
                    when (fieldNum) {
                        1 -> protocolVersion = v.toInt()
                        5 -> payloadType = v.toInt()
                    }
                }
                2 -> {
                    val (len, afterLen) = readVarint(payload, idx)
                    if (len < 0L || len > (payload.size - afterLen).toLong()) break
                    val end = afterLen + len.toInt()
                    val bytes = payload.copyOfRange(afterLen, end)
                    idx = end
                    val text = String(bytes, Charsets.UTF_8)
                    when (fieldNum) {
                        2 -> sourceId = text
                        3 -> destinationId = text
                        4 -> namespace = text
                        6 -> payloadUtf8 = text
                    }
                }
                else -> break
            }
        }
        return CastWireMessage(
            protocolVersion = protocolVersion,
            sourceId = sourceId,
            destinationId = destinationId,
            namespace = namespace,
            payloadType = payloadType,
            payloadUtf8 = payloadUtf8,
        )
    }

    private fun writeVarintField(out: ByteArrayOutputStream, fieldNumber: Int, value: Long) {
        writeVarint(out, ((fieldNumber shl 3) or 0).toLong())
        writeVarint(out, value)
    }

    private fun writeStringField(out: ByteArrayOutputStream, fieldNumber: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeVarint(out, ((fieldNumber shl 3) or 2).toLong())
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeVarint(out: ByteArrayOutputStream, v: Long) {
        var value = v
        while (true) {
            if ((value and 0x7FL.inv()) == 0L) {
                out.write(value.toInt())
                return
            }
            out.write(((value.toInt() and 0x7F) or 0x80))
            value = value ushr 7
        }
    }

    private fun readVarint(buf: ByteArray, start: Int): Pair<Long, Int> {
        var shift = 0
        var result = 0L
        var i = start
        while (i < buf.size && shift < 64) {
            val b = buf[i++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result to i
            shift += 7
        }
        return result to i
    }
}
