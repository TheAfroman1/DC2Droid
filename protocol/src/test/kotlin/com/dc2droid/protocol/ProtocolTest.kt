package com.dc2droid.protocol

import com.dc2droid.protocol.CardSync.Choice
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProtocolTest {
    @Test fun messagesAreNeverAMultipleOfThePacketSize() {
        val sizes = listOf(
            Protocol.hello(true).size, Protocol.input(DcInput(), 0).size, Protocol.cardDone(true, "card1").size,
            Protocol.cardEject(false).size, Protocol.cardSend(true).size,
            Protocol.cardBlock(ByteArray(Protocol.CARD_BYTES), 0).size,
        )
        sizes.forEach { assertTrue(it % Protocol.PACKET_FS != 0, "size $it") }
        assertEquals(536, Protocol.CARD_BLOCK_XFER)
    }

    @Test fun inputLayoutMatchesPsp2dcInput() {
        val m = Protocol.input(DcInput(Protocol.BTN_A or Protocol.BTN_D, 10, 250, 0, 255), 7)
        assertContentEquals(byteArrayOf('D'.code.toByte(), 'C'.code.toByte(), 2, 8, 0x01, 0x08, 10, 250.toByte(), 0, 255.toByte(), 7, 0), m)
    }

    @Test fun framingSplitsMultiplesOf64() {
        assertEquals(listOf(48, 16), UsbFraming.transfers(ByteArray(64)).map { it.size })
        assertEquals(listOf(12), UsbFraming.transfers(ByteArray(12)).map { it.size })
        assertTrue(UsbFraming.isSync(Protocol.SYNC, 16))
        assertFalse(UsbFraming.isSync(Protocol.hello(false) + ByteArray(8), 16))
    }

    @Test fun parserFindsMessagesAcrossTransfersAndSkipsJunk() {
        val got = mutableListOf<Pair<Int, Int>>()
        val p = StreamParser { t, pl -> got += t to pl.size }
        val stream = byteArrayOf(1, 2, 3) + Protocol.message(0x11, ByteArray(192)) + Protocol.message(0x10, ByteArray(48))
        p.feed(stream.copyOfRange(0, 50))
        p.feed(stream.copyOfRange(50, stream.size))
        assertEquals(listOf(0x11 to 192, 0x10 to 48), got)
        assertEquals(3, p.badBytes)
    }

    @Test fun lcdIsTurnedHalfRound() {
        val lcd = ByteArray(192)
        lcd[0] = 0x80.toByte()               // the Dreamcast's top-left dot
        val d = VmuLcd.dots(lcd)
        assertTrue(d[48 * 32 - 1])            // the player's bottom-right
        assertEquals(1, d.count { it })
    }

    @Test fun crcIsZlibs() {
        assertEquals(0xCBF43926L, cardCrc("123456789".toByteArray()))
    }

    @Test fun padMapping() {
        val i = PadMapper.map(PadState(a = true, hatY = -1f, stickX = 1f, stickY = -1f, l1 = true, r2 = 0.5f))
        assertEquals(Protocol.BTN_A or Protocol.BTN_UP, i.buttons)
        assertEquals(255, i.stickX); assertEquals(0, i.stickY)
        assertEquals(255, i.triggerL); assertEquals(128, i.triggerR)
        assertEquals(128, PadMapper.stick(0.1f, 0.15f))
        assertEquals(Protocol.BTN_B, PadMapper.map(PadState(a = true), PadConfig(swapFaceButtons = true)).buttons)
    }

    /** PSP2DC's scripts/dev/card-sync-test.c, case for case. */
    @Test fun cardSyncTable() {
        val a = 1L; val b = 2L; val aDc = 3L; val aPsp = 4L
        fun s(have: Int, mine: Int, haveOurs: Int, ours: Long, ad: Long, baseIsA: Int, base: Long) =
            CardSync.choose(CardSync.State(have == 1, mine == 1, haveOurs == 1, ours, ad, baseIsA == 1, base))
        assertEquals(Choice.PUT_OURS, s(1, 0, 1, a, a, 1, a))
        assertEquals(Choice.TAKE, s(1, 0, 1, a, aDc, 1, a))
        assertEquals(Choice.KEEP_BOTH, s(1, 0, 1, aPsp, aDc, 1, a))
        assertEquals(Choice.KEEP_BOTH, s(1, 0, 0, 0, a, 1, a))
        assertEquals(Choice.SAME, s(1, 1, 1, a, a, 1, a))
        assertEquals(Choice.TAKE, s(1, 1, 1, a, aDc, 1, a))
        assertEquals(Choice.PUT_OURS, s(1, 1, 1, aPsp, a, 1, a))
        assertEquals(Choice.KEEP_BOTH, s(1, 1, 1, aPsp, aDc, 1, a))
        assertEquals(Choice.SAME, s(1, 1, 1, a, a, 0, 0))
        assertEquals(Choice.KEEP_BOTH, s(1, 1, 1, a, b, 0, 0))
        assertEquals(Choice.KEEP_BOTH, s(1, 1, 1, aPsp, aDc, 0, b))
        assertEquals(Choice.ADOPT, s(0, 0, 0, 0, a, 0, 0))
    }
}
