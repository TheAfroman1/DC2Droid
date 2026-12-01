package com.dc2droid.protocol

/**
 * The adapter's messages out of the byte stream, however the USB transfers cut it.
 * Bytes that are not a message start are skipped (counted in [badBytes]), as the PSP does.
 */
class StreamParser(private val onMessage: (type: Int, payload: ByteArray) -> Unit) {
    private val buf = ByteArray(4096)
    private var have = 0
    var badBytes = 0L
        private set

    fun reset() { have = 0 }

    fun feed(data: ByteArray, len: Int = data.size) {
        var off = 0
        while (off < len) {
            val n = minOf(len - off, buf.size - have)
            data.copyInto(buf, have, off, off + n)
            have += n
            off += n
            drain()
            if (have == buf.size) have = 0   // a message never is this long
        }
    }

    private fun drain() {
        var pos = 0
        while (have - pos >= Protocol.HEADER_LEN) {
            if (buf[pos] != Protocol.MAGIC0 || buf[pos + 1] != Protocol.MAGIC1) { pos++; badBytes++; continue }
            val len = buf[pos + 3].toInt() and 0xFF
            val total = Protocol.HEADER_LEN + len
            if (have - pos < total) break
            val payload = buf.copyOfRange(pos + Protocol.HEADER_LEN, pos + total)
            onMessage(buf[pos + 2].toInt() and 0xFF, payload)
            pos += total
        }
        buf.copyInto(buf, 0, pos, have)
        have -= pos
    }
}

/**
 * How the handheld cuts what it sends into bulk transfers. The adapter's reads
 * complete on a short packet, so no transfer may be a multiple of the
 * full-speed packet size: such a transfer is sent as two (PSPExp's rule).
 */
object UsbFraming {
    fun transfers(data: ByteArray): List<ByteArray> =
        if (data.isNotEmpty() && data.size % Protocol.PACKET_FS == 0)
            listOf(data.copyOfRange(0, data.size - Protocol.SPLIT), data.copyOfRange(data.size - Protocol.SPLIT, data.size))
        else listOf(data)

    fun isSync(data: ByteArray, len: Int): Boolean =
        len == Protocol.SYNC_LEN && (0 until len).all { data[it] == Protocol.SYNC[it] }
}

/** The VMU's screen. The Dreamcast draws it upside down for a VMU sitting in a pad, so it is turned half round. */
object VmuLcd {
    /** true = a dark dot, row by row, as the player sees it (48 x 32). */
    fun dots(lcd: ByteArray): BooleanArray {
        val out = BooleanArray(Protocol.LCD_WIDTH * Protocol.LCD_HEIGHT)
        for (y in 0 until Protocol.LCD_HEIGHT) for (x in 0 until Protocol.LCD_WIDTH) {
            val bit = (lcd[y * 6 + x / 8].toInt() shr (7 - x % 8)) and 1
            val sx = Protocol.LCD_WIDTH - 1 - x
            val sy = Protocol.LCD_HEIGHT - 1 - y
            out[sy * Protocol.LCD_WIDTH + sx] = bit != 0
        }
        return out
    }
}
