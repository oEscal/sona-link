package io.github.oescal.sony.protocol

data class Frame(val type: Int, val sequence: Int, val payload: ByteArray)

object Framing {
    const val ACK = 1
    const val DATA = 12
    const val MAX_FRAME = 65536
    fun encode(frame: Frame): ByteArray {
        require(frame.sequence in 0..1)
        require(frame.payload.size < MAX_FRAME / 2)
        val body = bytes(frame.type, frame.sequence,
            frame.payload.size ushr 24, frame.payload.size ushr 16,
            frame.payload.size ushr 8, frame.payload.size) + frame.payload
        val checked = body + body.sumOf { it.u() }.toByte()
        val out = ArrayList<Byte>()
        out.add(0x3e)
        for (byte in checked) when (byte.u()) {
            0x3c, 0x3d, 0x3e -> { out.add(0x3d); out.add((byte.u() xor 0x10).toByte()) }
            else -> out.add(byte)
        }
        out.add(0x3c)
        return out.toByteArray()
    }
    fun decode(encoded: ByteArray): Frame {
        require(encoded.size >= 2 && encoded.first().u() == 0x3e && encoded.last().u() == 0x3c)
        val body = ArrayList<Byte>()
        var index = 1
        while (index < encoded.lastIndex) {
            val value = encoded[index++].u()
            if (value == 0x3d) {
                require(index < encoded.lastIndex)
                val escaped = encoded[index++].u()
                require(escaped in 0x2c..0x2e)
                body.add((escaped xor 0x10).toByte())
            } else body.add(value.toByte())
        }
        require(body.size >= 7)
        val size = (body[2].u().toLong() shl 24) or (body[3].u().toLong() shl 16) or
            (body[4].u().toLong() shl 8) or body[5].u().toLong()
        require(size == body.size.toLong() - 7 && size < MAX_FRAME)
        require(body.dropLast(1).sumOf { it.u() }.and(255) == body.last().u())
        require(body[1].u() in 0..1)
        return Frame(body[0].u(), body[1].u(), body.subList(6, body.lastIndex).toByteArray())
    }
}

/** Resynchronises at the next start marker; a malformed packet never kills the reader. */
class FrameDecoder {
    private val pending = ArrayList<Byte>()
    fun feed(chunk: ByteArray): List<Frame> = buildList {
        for (byte in chunk) {
            if (byte.u() == 0x3e) pending.clear()
            if (pending.isEmpty() && byte.u() != 0x3e) continue
            pending.add(byte)
            if (pending.size > Framing.MAX_FRAME) { pending.clear(); continue }
            if (byte.u() == 0x3c) {
                runCatching { Framing.decode(pending.toByteArray()) }.getOrNull()?.let(::add)
                pending.clear()
            }
        }
    }
}
