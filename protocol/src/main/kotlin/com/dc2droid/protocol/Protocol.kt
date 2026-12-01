package com.dc2droid.protocol

/**
 * The PSP2DC protocol, version 8, as protocol/psp2dc_protocol.h in PSP2DC
 * (https://github.com/pleft/PSP2DC) defines it. The handheld takes the PSP's
 * place, so it says exactly what the PSP says: the adapter cannot tell them
 * apart once the link is up.
 *
 * Every message is 'D', 'C', type, payload length (0..255), payload. All
 * multi-byte fields are little endian.
 */
object Protocol {
    const val VERSION = 8

    const val MAGIC0: Byte = 'D'.code.toByte()
    const val MAGIC1: Byte = 'C'.code.toByte()
    const val HEADER_LEN = 4

    /** The 16-byte packet the adapter opens (and reopens) the link with; echoed back as it is. */
    val SYNC = byteArrayOf(
        'S'.code.toByte(), 'Y'.code.toByte(), 'N'.code.toByte(), 'C'.code.toByte(),
        'P'.code.toByte(), 'S'.code.toByte(), 'P'.code.toByte(), 'E'.code.toByte(),
        'X'.code.toByte(), 'P'.code.toByte(), 0x01, 0, 0, 0, 0, 0,
    )
    const val SYNC_LEN = 16

    /** Full-speed bulk packet size: no transfer may be a multiple of it (see [UsbFraming]). */
    const val PACKET_FS = 64
    const val SPLIT = 16

    // handheld -> adapter
    const val MSG_HELLO = 0x01
    const val MSG_INPUT = 0x02
    const val MSG_CARD_PART = 0x03
    const val MSG_CARD_DONE = 0x04
    const val MSG_CARD_EJECT = 0x05
    const val MSG_CARD_SEND = 0x06
    const val MSG_KEYBOARD = 0x07
    const val MSG_COMP_EVENT = 0x08

    // adapter -> handheld
    const val MSG_STATUS = 0x10
    const val MSG_LCD = 0x11
    const val MSG_CARD_STATE = 0x12
    const val MSG_CARD_SAVE = 0x13
    const val MSG_GAME_ID = 0x14
    const val MSG_COMP_DATA = 0x15
    const val MSG_COMP_RESET = 0x16

    const val HELLO_HAS_CARD = 0x01

    const val CARD_BLOCKS = 256
    const val CARD_BLOCK_SIZE = 512
    const val CARD_PART_SIZE = 128
    const val CARD_PARTS = 4
    const val CARD_BYTES = CARD_BLOCKS * CARD_BLOCK_SIZE
    const val CARD_PART_PAYLOAD = 2 + CARD_PART_SIZE
    const val CARD_BLOCK_XFER = CARD_PARTS * (HEADER_LEN + CARD_PART_PAYLOAD)
    const val CARD_NAME_LEN = 32
    const val CARD_EMPTY = 0
    const val CARD_LOADED = 1
    const val CARD_STATE_LEN = 4 + 4 + CARD_NAME_LEN
    const val EJECT_DISCARD = 0x01

    const val GAME_ID_LEN = 12 + 128

    const val LCD_BYTES = 192
    const val LCD_WIDTH = 48
    const val LCD_HEIGHT = 32

    const val STATUS_OLD_LEN = 18

    const val BTN_A = 0x0001
    const val BTN_B = 0x0002
    const val BTN_X = 0x0004
    const val BTN_Y = 0x0008
    const val BTN_START = 0x0010
    const val BTN_UP = 0x0020
    const val BTN_DOWN = 0x0040
    const val BTN_LEFT = 0x0080
    const val BTN_RIGHT = 0x0100
    const val BTN_Z = 0x0200
    const val BTN_C = 0x0400
    const val BTN_D = 0x0800

    /** One message, header and all. */
    fun message(type: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        require(payload.size <= 255) { "payload too long: ${payload.size}" }
        val m = ByteArray(HEADER_LEN + payload.size)
        m[0] = MAGIC0; m[1] = MAGIC1; m[2] = type.toByte(); m[3] = payload.size.toByte()
        payload.copyInto(m, HEADER_LEN)
        return m
    }

    fun hello(hasCard: Boolean): ByteArray =
        message(MSG_HELLO, byteArrayOf(VERSION.toByte(), (if (hasCard) HELLO_HAS_CARD else 0).toByte(), 0, 0))

    fun input(i: DcInput, seq: Int): ByteArray = message(
        MSG_INPUT,
        byteArrayOf(
            (i.buttons and 0xFF).toByte(), ((i.buttons shr 8) and 0xFF).toByte(),
            i.stickX.toByte(), i.stickY.toByte(), i.triggerL.toByte(), i.triggerR.toByte(),
            seq.toByte(), 0,
        ),
    )

    fun cardDone(sent: Boolean, name: String): ByteArray {
        val p = ByteArray(4 + CARD_NAME_LEN)
        p[0] = if (sent) 1 else 0
        cString(name).copyInto(p, 4)
        return message(MSG_CARD_DONE, p)
    }

    fun cardEject(discard: Boolean): ByteArray =
        message(MSG_CARD_EJECT, byteArrayOf((if (discard) EJECT_DISCARD else 0).toByte(), 0, 0, 0))

    fun cardSend(all: Boolean): ByteArray =
        message(MSG_CARD_SEND, byteArrayOf((if (all) 1 else 0).toByte(), 0, 0, 0))

    /** One block of a card as one transfer: its four CARD_PART messages (536 bytes). */
    fun cardBlock(card: ByteArray, block: Int): ByteArray {
        val out = ByteArray(CARD_BLOCK_XFER)
        var o = 0
        for (part in 0 until CARD_PARTS) {
            out[o] = MAGIC0; out[o + 1] = MAGIC1; out[o + 2] = MSG_CARD_PART.toByte(); out[o + 3] = CARD_PART_PAYLOAD.toByte()
            out[o + 4] = block.toByte(); out[o + 5] = part.toByte()
            card.copyInto(out, o + 6, block * CARD_BLOCK_SIZE + part * CARD_PART_SIZE,
                block * CARD_BLOCK_SIZE + (part + 1) * CARD_PART_SIZE)
            o += HEADER_LEN + CARD_PART_PAYLOAD
        }
        return out
    }

    /** A card name as the protocol carries it: at most 31 bytes, NUL-terminated, NUL-padded. */
    fun cString(s: String, len: Int = CARD_NAME_LEN): ByteArray {
        val b = s.toByteArray(Charsets.ISO_8859_1)
        val out = ByteArray(len)
        b.copyInto(out, 0, 0, minOf(b.size, len - 1))
        return out
    }

    fun readCString(p: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && p[end] != 0.toByte()) end++
        return String(p, off, end - off, Charsets.ISO_8859_1)
    }

    fun u16(p: ByteArray, off: Int): Int = (p[off].toInt() and 0xFF) or ((p[off + 1].toInt() and 0xFF) shl 8)
    fun u32(p: ByteArray, off: Int): Long = (u16(p, off).toLong()) or (u16(p, off + 2).toLong() shl 16)
}

/** The Dreamcast controller state to present. Sticks: 0 left/up, 128 centre, 255 right/down. */
data class DcInput(
    val buttons: Int = 0,
    val stickX: Int = 128,
    val stickY: Int = 128,
    val triggerL: Int = 0,
    val triggerR: Int = 0,
)

/** What the adapter said about the card it holds (CARD_STATE). */
data class CardState(val state: Int, val crc: Long, val name: String) {
    companion object {
        fun parse(p: ByteArray): CardState =
            CardState(p[0].toInt() and 0xFF, Protocol.u32(p, 4), Protocol.readCString(p, 8, Protocol.CARD_NAME_LEN))
    }
}

/** The parts of the adapter's STATUS this app uses. Older adapters send shorter ones. */
data class AdapterStatus(val uptimeMs: Long, val version: Int, val hasCard: Boolean, val cardPending: Int) {
    companion object {
        fun parse(p: ByteArray): AdapterStatus? {
            if (p.size < Protocol.STATUS_OLD_LEN) return null
            return AdapterStatus(Protocol.u32(p, 0), p[4].toInt() and 0xFF, (p[5].toInt() and 1) != 0, Protocol.u16(p, 16))
        }
    }
}

/** openMenu's Game ID for the disc it is starting. */
data class GameId(val id: String, val name: String) {
    companion object {
        fun parse(p: ByteArray): GameId = GameId(Protocol.readCString(p, 0, 12).trim(), Protocol.readCString(p, 12, 128).trim())
    }
}
