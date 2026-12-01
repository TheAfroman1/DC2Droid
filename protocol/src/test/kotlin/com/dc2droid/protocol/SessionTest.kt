package com.dc2droid.protocol

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MemoryStore : CardStore {
    val files = mutableMapOf<String, ByteArray>()
    override fun read(name: String) = files.entries.firstOrNull { it.key.equals(name, true) }?.value?.copyOf()
    override fun write(name: String, data: ByteArray): Boolean { files[name] = data.copyOf(); return true }
    override fun exists(name: String) = files.keys.any { it.equals(name, true) }
    override var current = "card1"
    override var baseName = ""
    override var baseCrc = 0L
}

/** Plays the adapter: records what the handheld sends, answers as the firmware would. */
class FakeAdapter {
    val sent = mutableListOf<Pair<Int, ByteArray>>()
    private val parser = StreamParser { t, p -> sent += t to p }
    fun take(b: ByteArray): Boolean { parser.feed(b); return true }
    fun types() = sent.map { it.first }
    fun clear() = sent.clear()
}

class SessionTest {
    private var now = 0L
    private val adapter = FakeAdapter()
    private val store = MemoryStore()

    private fun session() = Session(adapter::take, store, { now })

    private fun cardState(state: Int, crc: Long = 0, name: String = ""): ByteArray {
        val p = ByteArray(Protocol.CARD_STATE_LEN)
        p[0] = state.toByte()
        for (i in 0 until 4) p[4 + i] = (crc shr (8 * i)).toByte()
        Protocol.cString(name).copyInto(p, 8)
        return Protocol.message(Protocol.MSG_CARD_STATE, p)
    }

    private fun cardSaveBlock(block: Int, fill: Byte): ByteArray {
        var out = ByteArray(0)
        for (part in 0 until 4) {
            val p = ByteArray(Protocol.CARD_PART_PAYLOAD) { fill }
            p[0] = block.toByte(); p[1] = part.toByte()
            out += Protocol.message(Protocol.MSG_CARD_SAVE, p)
        }
        return out
    }

    private fun card(fill: Int) = ByteArray(Protocol.CARD_BYTES) { fill.toByte() }

    @Test fun helloThenInputEveryFrame() {
        val s = session()
        s.linkUp()
        s.tick(DcInput()); s.tick(DcInput())
        assertEquals(listOf(Protocol.MSG_HELLO, Protocol.MSG_INPUT, Protocol.MSG_INPUT), adapter.types())
        assertEquals(0, adapter.sent[0].second[1].toInt())   // no card here yet
    }

    @Test fun emptyAdapterGetsOurCard() {
        store.files["card1"] = card(0x42)
        val s = session()
        s.linkUp(); s.tick(DcInput())
        assertEquals(1, adapter.sent[0].second[1].toInt())   // HELLO: has a card
        adapter.clear()
        s.received(cardState(Protocol.CARD_EMPTY)); s.tick(DcInput())
        val parts = adapter.sent.filter { it.first == Protocol.MSG_CARD_PART }
        assertEquals(1024, parts.size)
        val done = adapter.sent.first { it.first == Protocol.MSG_CARD_DONE }.second
        assertEquals(1, done[0].toInt())
        assertEquals("card1", Protocol.readCString(done, 4, 32))
        assertEquals("card1", store.baseName); assertEquals(cardCrc(card(0x42)), store.baseCrc)
    }

    @Test fun noCardAnywhereTakesTheFormattedOneAndSavesWhenQuiet() {
        val s = session()
        s.linkUp(); s.tick(DcInput())
        s.received(cardState(Protocol.CARD_EMPTY)); s.tick(DcInput())
        val done = adapter.sent.first { it.first == Protocol.MSG_CARD_DONE }.second
        assertEquals(0, done[0].toInt())
        for (b in 0 until 256) s.received(cardSaveBlock(b, 7))
        now += 500; s.tick(DcInput())
        assertTrue(store.files.isEmpty())                     // not yet: blocks may still come
        now += 300; s.tick(DcInput())
        assertContentEquals(ByteArray(Protocol.CARD_BYTES) { if (it % 128 < 0) 0 else 7 }, store.files["card1"])
        assertEquals(cardCrc(store.files["card1"]!!), store.baseCrc)
    }

    @Test fun sameCardOnReconnectAsksOnlyForNewBlocks() {
        store.files["card1"] = card(1); store.baseName = "card1"; store.baseCrc = cardCrc(card(1))
        val s = session()
        s.linkUp(); s.tick(DcInput()); adapter.clear()
        s.received(cardState(Protocol.CARD_LOADED, cardCrc(card(1)), "card1")); s.tick(DcInput())
        val send = adapter.sent.first { it.first == Protocol.MSG_CARD_SEND }.second
        assertEquals(0, send[0].toInt())
    }

    @Test fun bothChangedKeepsTheDreamcastsCopyAside() {
        store.files["card1"] = card(2); store.baseName = "card1"; store.baseCrc = cardCrc(card(1))
        val s = session()
        s.linkUp(); s.tick(DcInput()); adapter.clear()
        s.received(cardState(Protocol.CARD_LOADED, cardCrc(card(3)), "card1")); s.tick(DcInput())
        assertEquals(1, adapter.sent.first { it.first == Protocol.MSG_CARD_SEND }.second[0].toInt())
        assertEquals("card1-dc", s.cardName)
        for (b in 0 until 256) s.received(cardSaveBlock(b, 3))
        // the adapter still has blocks to send: ours waits
        s.received(Protocol.message(Protocol.MSG_STATUS, ByteArray(18).also { it[4] = 8; it[16] = 3 }))
        now += 1000; adapter.clear(); s.tick(DcInput())
        assertNotNull(store.files["card1-dc"])
        assertContentEquals(card(2), store.files["card1"])   // ours untouched
        assertTrue(Protocol.MSG_CARD_EJECT !in adapter.types())
        // the adapter's copy has all come: ours goes back in
        s.received(Protocol.message(Protocol.MSG_STATUS, ByteArray(18).also { it[4] = 8 }))
        adapter.clear(); s.tick(DcInput())
        assertTrue(Protocol.MSG_CARD_EJECT in adapter.types())
        s.received(cardState(Protocol.CARD_EMPTY)); adapter.clear(); s.tick(DcInput())
        assertEquals("card1", s.cardName)
        assertEquals(1024, adapter.sent.count { it.first == Protocol.MSG_CARD_PART })
    }
}
