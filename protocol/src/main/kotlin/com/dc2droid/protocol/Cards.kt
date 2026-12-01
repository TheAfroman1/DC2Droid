package com.dc2droid.protocol

import java.util.zip.CRC32

/** Where memory cards live: 128 KB images, one per name (the usual VMU dump). */
interface CardStore {
    fun read(name: String): ByteArray?
    fun write(name: String, data: ByteArray): Boolean
    fun exists(name: String): Boolean
    /** The card the player has in use, kept between runs. */
    var current: String
    /** The last copy of a card both sides had: its name and CRC (see [CardSync]). */
    var baseName: String
    var baseCrc: Long

    /** Keeps the file as it is now, once a session, before it is first written over. */
    fun backup(name: String) {}

    /** A name not yet taken: [name] + [suffix], then with a number. */
    fun unique(name: String, suffix: String): String? {
        val stem = name.take(Protocol.CARD_NAME_LEN - 1 - suffix.length - 2)
        if (!exists(stem + suffix)) return stem + suffix
        for (i in 2..99) if (!exists("$stem$suffix$i")) return "$stem$suffix$i"
        return null
    }
}

/** zlib's CRC-32, which is psp2dc_crc32 started from 0. */
fun cardCrc(card: ByteArray): Long = CRC32().apply { update(card, 0, card.size) }.value

/**
 * Which copy of a card counts when the adapter still holds one from before
 * (the handheld was unplugged or the app restarted). A straight port of
 * PSP2DC's psp/app/card_sync.c: nothing is ever written over a copy that
 * changed since the last copy both had (the base).
 */
object CardSync {
    enum class Choice {
        /** No card at all here: the adapter's becomes it. */
        ADOPT,
        /** The copies are the same and it is the player's card: only new blocks are to come. */
        SAME,
        /** The adapter's is no newer: it lets go and ours goes in. */
        PUT_OURS,
        /** Only the adapter's changed: it comes into that card, then ours goes in. */
        TAKE,
        /** Both changed, or not known: it comes into a new card, then ours goes in. */
        KEEP_BOTH,
    }

    data class State(
        val haveCard: Boolean,
        val aIsMine: Boolean,
        val haveOurs: Boolean,
        val ours: Long,
        val a: Long,
        val baseIsA: Boolean,
        val base: Long,
    )

    fun choose(s: State): Choice = when {
        !s.haveCard -> Choice.ADOPT
        s.haveOurs && s.ours == s.a -> if (s.aIsMine) Choice.SAME else Choice.PUT_OURS
        s.haveOurs && s.baseIsA && s.ours == s.base -> Choice.TAKE
        s.haveOurs && s.baseIsA && s.a == s.base -> Choice.PUT_OURS
        else -> Choice.KEEP_BOTH
    }
}
