package com.dc2droid.app

import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.ParcelFileDescriptor
import android.util.Log
import com.dc2droid.protocol.Protocol
import com.dc2droid.protocol.Session
import com.dc2droid.protocol.UsbFraming
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * The USB link to the adapter, with the handheld as an Android Open Accessory:
 * one bulk IN and one bulk OUT, each a byte stream, as PSPExp's driver gives
 * the PSP. This class does what that driver does: it answers the adapter's
 * sync packet and keeps every transfer off a multiple of 64 bytes.
 */
class AccessoryLink(
    private val usb: UsbManager,
    private val session: Session,
    private val onState: (State) -> Unit,
) {
    enum class State { CLOSED, WAITING_FOR_SYNC, CONNECTED }

    private var pfd: ParcelFileDescriptor? = null
    private var output: FileOutputStream? = null
    private var reader: Thread? = null
    @Volatile var accessory: UsbAccessory? = null
        private set

    @Synchronized
    fun open(acc: UsbAccessory): Boolean {
        if (accessory == acc && pfd != null) return true
        close()
        val fd = usb.openAccessory(acc) ?: return false
        pfd = fd
        accessory = acc
        val input = FileInputStream(fd.fileDescriptor)
        output = FileOutputStream(fd.fileDescriptor)
        onState(State.WAITING_FOR_SYNC)
        reader = Thread({ readLoop(input) }, "dc2droid-usb-read").apply { start() }
        return true
    }

    private fun readLoop(input: FileInputStream) {
        // Android's accessory reads must be at least 16 KB; one read is one bulk transfer
        val buf = ByteArray(16384)
        var synced = false
        try {
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                if (UsbFraming.isSync(buf, n)) {
                    // the adapter (re)opens the link: echo it, then a new session
                    if (!write(Protocol.SYNC)) break
                    synced = true
                    session.linkUp()
                    onState(State.CONNECTED)
                } else if (synced) {
                    session.received(buf, n)
                }
            }
        } catch (e: IOException) {
            Log.i(TAG, "accessory read ended: ${e.message}")
        }
        session.linkDown()
        close()
    }

    /** Sends a run of messages as one transfer (two when it is a multiple of 64 bytes). */
    fun write(data: ByteArray): Boolean {
        val out = output ?: return false
        return try {
            synchronized(this) { for (t in UsbFraming.transfers(data)) out.write(t) }
            true
        } catch (e: IOException) {
            Log.w(TAG, "accessory write failed: ${e.message}")
            false
        }
    }

    @Synchronized
    fun close() {
        val had = pfd != null
        try { pfd?.close() } catch (_: IOException) {}
        pfd = null
        output = null
        accessory = null
        reader = null
        if (had) { session.linkDown(); onState(State.CLOSED) }
    }

    companion object { private const val TAG = "AccessoryLink" }
}
