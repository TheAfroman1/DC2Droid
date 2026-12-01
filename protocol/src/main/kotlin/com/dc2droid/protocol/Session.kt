package com.dc2droid.protocol

import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The handheld's side of a link to the adapter: what PSP2DC's psp/app/main.c
 * does with the link, without the PSP. Transport-free, so it is tested on the
 * computer against a fake adapter.
 *
 * Threads: [received], [linkUp] and [linkDown] come from the USB reader;
 * [tick] runs once a frame on one other thread, which is the only one that
 * sends. Card bytes are guarded by [lock].
 */
class Session(
    private val send: (ByteArray) -> Boolean,
    private val store: CardStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val events: Events = object : Events {},
) {
    interface Events {
        fun lcd(dots: BooleanArray) {}
        fun status(s: AdapterStatus) {}
        fun notice(text: String) {}
        fun gameId(g: GameId) {}
        fun cardNote(text: String) {}
    }

    companion object {
        /** This long with no block coming before the card's file is written. */
        const val CARD_QUIET_MS = 700L
    }

    private val lock = Any()
    private val parser = StreamParser(::handle)
    private val states = ConcurrentLinkedQueue<CardState>()

    @Volatile private var generation = 0
    private var helloGeneration = -1
    @Volatile var connected = false
        private set

    // the card in use
    var cardName: String = store.current
        private set
    private val card = ByteArray(Protocol.CARD_BYTES)
    private var cardHave = false
    @Volatile private var cardDirty = false
    @Volatile private var cardLastMs = 0L
    @Volatile private var cardBlocksIn = 0
    @Volatile private var cardRxOk = false

    // what the two sides agreed on
    private var adapterCard = ""     // the card the adapter holds, once both agree on it
    private var switchTo = ""        // the card to change to once the adapter has let go
    private var switchAuto = false   // switchTo is ours (cardDecide), not the player's
    private var returnTo = ""        // the card to change back to once the adapter's has come
    private var returnAfterMs = 0L
    private var dumpFrom = 0
    private var sessionBackup = ""
    @Volatile var status: AdapterStatus? = null
        private set
    private var versionTold = false
    private var seq = 0

    var note: String = "new"
        private set(v) { field = v; events.cardNote(v) }

    init { load() }

    /** The card named in the settings, or none: the adapter's freshly formatted card then becomes it. */
    private fun load() {
        val img = store.read(cardName) ?: return
        img.copyInto(card)
        cardHave = true
        note = "on this device"
    }

    // ---- reader thread ----

    /** The adapter synced the link (the sync packet was echoed): a new session. */
    fun linkUp() { parser.reset(); generation++; connected = true }

    fun linkDown() { connected = false; parser.reset() }

    fun received(data: ByteArray, len: Int = data.size) = parser.feed(data, len)

    private fun handle(type: Int, p: ByteArray) {
        when (type) {
            Protocol.MSG_STATUS -> AdapterStatus.parse(p)?.let { status = it; events.status(it) }
            Protocol.MSG_CARD_STATE -> if (p.size == Protocol.CARD_STATE_LEN) states.add(CardState.parse(p))
            Protocol.MSG_CARD_SAVE -> if (p.size == Protocol.CARD_PART_PAYLOAD) cardSave(p)
            Protocol.MSG_LCD -> if (p.size == Protocol.LCD_BYTES) events.lcd(VmuLcd.dots(p))
            Protocol.MSG_GAME_ID -> if (p.size == Protocol.GAME_ID_LEN) events.gameId(GameId.parse(p))
            // keyboard and the companion: later phases
        }
    }

    private fun cardSave(p: ByteArray) {
        val block = p[0].toInt() and 0xFF
        val part = p[1].toInt() and 0xFF
        if (part >= Protocol.CARD_PARTS) return
        synchronized(lock) {
            if (!cardRxOk) return
            p.copyInto(card, block * Protocol.CARD_BLOCK_SIZE + part * Protocol.CARD_PART_SIZE, 2, 2 + Protocol.CARD_PART_SIZE)
            cardHave = true
            cardLastMs = clock()
            cardDirty = true
            if (part == Protocol.CARD_PARTS - 1) cardBlocksIn++
        }
    }

    // ---- tick thread ----

    /** Once a frame: the card's business, then the pad. */
    fun tick(input: DcInput) {
        saveIfQuiet()
        if (!connected) return
        val gen = generation
        if (gen != helloGeneration) {   // a new link: say who we are
            helloGeneration = gen
            cardRxOk = false
            sessionBackup = ""
            adapterCard = ""; switchTo = ""
            states.clear()               // the answer to this hello is the next one
            send(Protocol.hello(cardHave))
        }
        while (true) cardStateReceived(states.poll() ?: break)
        val st = status
        if (returnTo.isNotEmpty() && switchTo.isEmpty() && clock() >= returnAfterMs &&
            cardBlocksIn - dumpFrom >= Protocol.CARD_BLOCKS && (st?.cardPending ?: 0) == 0 &&
            clock() - cardLastMs > CARD_QUIET_MS
        ) {
            cardEject(returnTo, automatic = true, discard = false)
            returnTo = ""
        }
        if (st != null && st.version != Protocol.VERSION && !versionTold) {
            events.notice("Update the adapter's firmware (it speaks protocol ${st.version}, this app ${Protocol.VERSION})")
            versionTold = true
        }
        send(Protocol.input(input, seq++ and 0xFF))
    }

    private fun cardStateReceived(cs: CardState) {
        var answered = false
        if (switchTo.isNotEmpty()) {                 // the answer to a CARD_EJECT
            answered = true
            if (cs.state == Protocol.CARD_EMPTY) {
                adapterCard = ""
                if (!switchTo.equals(cardName, ignoreCase = true)) {
                    events.notice(if (cardChange(switchTo)) "Card changed" else "Could not read that card: kept")
                }
            } else if (switchAuto) {                 // ours: again in a moment
                returnTo = switchTo
                returnAfterMs = clock() + 1000
            } else events.notice("Card busy, try again")
            switchTo = ""
            switchAuto = false
        }
        if (cs.state == Protocol.CARD_EMPTY) {
            cardRxOk = false                         // it has no card: nothing is to come
            if (cardHave) {
                val snap = synchronized(lock) { card.copyOf() }
                // a broken upload ends here, CARD_DONE unsent: the adapter stays
                // empty and the next link tries again
                if (upload(snap)) {
                    note = "in the Dreamcast"
                    baseSet(cardName, cardCrc(snap))
                    adapterCard = cardName
                    cardRxOk = true
                    send(Protocol.cardDone(true, cardName))
                } else note = "not sent to the adapter"
            } else {
                note = "new, from the Dreamcast"
                adapterCard = cardName
                cardRxOk = true
                send(Protocol.cardDone(false, cardName))
            }
        } else if (!answered) {
            cardDecide(cs)
        }
    }

    /** The card to the adapter: a block a transfer, nothing else meanwhile. */
    private fun upload(img: ByteArray): Boolean {
        for (block in 0 until Protocol.CARD_BLOCKS) if (!send(Protocol.cardBlock(img, block))) return false
        return true
    }

    private fun cardEject(to: String, automatic: Boolean, discard: Boolean) {
        switchTo = to
        switchAuto = automatic
        send(Protocol.cardEject(discard))
    }

    private fun cardSend(all: Boolean) {
        if (all) dumpFrom = cardBlocksIn
        cardRxOk = true
        send(Protocol.cardSend(all))
    }

    private fun baseSet(name: String, crc: Long) { store.baseName = name; store.baseCrc = crc }

    /** Puts another card in use, the one in use written first if it changed. */
    private fun cardChange(name: String): Boolean {
        val img = store.read(name) ?: return false
        synchronized(lock) {
            if (cardDirty && cardHave && store.write(cardName, card.copyOf())) cardDirty = false
            if (cardDirty) return false
            img.copyInto(card)
            cardName = name
            store.current = name
            cardHave = true
        }
        note = "on this device"
        return true
    }

    /** The adapter still holds a card from before: which copy counts (PSP2DC's card_decide). */
    private fun cardDecide(cs: CardState) {
        val aName = cs.name.ifEmpty { "dreamcast" }
        val mine = returnTo.ifEmpty { cardName }
        returnTo = ""
        val inUse = cardHave && aName.equals(cardName, ignoreCase = true)
        synchronized(lock) { if (cardDirty && cardHave && store.write(cardName, card.copyOf())) cardDirty = false }
        val img = if (inUse) null else store.read(aName)
        val ours = when {
            inUse -> synchronized(lock) { cardCrc(card) }
            img != null -> cardCrc(img)
            else -> null
        }
        val s = CardSync.State(
            haveCard = cardHave,
            aIsMine = aName.equals(mine, ignoreCase = true),
            haveOurs = ours != null,
            ours = ours ?: 0,
            a = cs.crc,
            baseIsA = store.baseName.isNotEmpty() && store.baseName.equals(aName, ignoreCase = true),
            base = store.baseCrc,
        )
        when (CardSync.choose(s)) {
            CardSync.Choice.ADOPT -> {
                cardName = aName; store.current = aName
                adapterCard = aName
                cardSend(true)
                note = "from the Dreamcast"
            }
            CardSync.Choice.SAME -> {
                baseSet(aName, cs.crc)
                if (!inUse) { cardEject(mine, automatic = true, discard = true); return }
                adapterCard = aName
                cardSend(false)
                note = "same as the Dreamcast's"
            }
            CardSync.Choice.PUT_OURS -> {
                if (ours != null && ours == cs.crc) baseSet(aName, cs.crc)
                cardEject(mine, automatic = true, discard = true)
            }
            CardSync.Choice.TAKE -> {
                if (!inUse && !cardChange(aName)) { events.notice("Could not open that card"); return }
                if (!s.aIsMine) returnTo = mine
                adapterCard = aName
                cardSend(true)
                events.notice("Saves from the Dreamcast")
            }
            CardSync.Choice.KEEP_BOTH -> {
                // both changed, or not known: the adapter's copy into a card of its own
                val kept = store.unique(aName, "-dc") ?: run { events.notice("No name for the Dreamcast's copy"); return }
                synchronized(lock) {
                    if (cardDirty && store.write(cardName, card.copyOf())) cardDirty = false
                    if (cardDirty) { events.notice("Could not save the card"); return }
                    if (img != null) img.copyInto(card)   // every block is sent: only a start
                    cardName = kept
                    cardHave = true
                }
                returnTo = mine
                adapterCard = aName                      // (not the card in use: no base)
                cardSend(true)
                note = "the Dreamcast's copy"
                events.notice("Dreamcast copy: $kept")
            }
        }
    }

    /** Writes the card a moment after the adapter's blocks stop coming. */
    fun saveIfQuiet() {
        if (!cardDirty || clock() - cardLastMs <= CARD_QUIET_MS) return
        val snap: ByteArray
        val name: String
        synchronized(lock) {
            if (!cardDirty) return
            cardDirty = false                        // before the copy: a block coming after it sets it again
            snap = card.copyOf()
            name = cardName
        }
        if (!sessionBackup.equals(name, ignoreCase = true)) { store.backup(name); sessionBackup = name }
        if (!store.write(name, snap)) {
            synchronized(lock) { cardDirty = true; cardLastMs = clock() }
            return
        }
        note = "saved"
        // what the adapter holds, or older: never ahead of it
        if (adapterCard.isNotEmpty() && adapterCard.equals(name, ignoreCase = true) && connected) baseSet(name, cardCrc(snap))
    }
}
