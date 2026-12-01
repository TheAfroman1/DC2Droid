package com.dc2droid.app

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import com.dc2droid.protocol.AdapterStatus
import com.dc2droid.protocol.GameId
import com.dc2droid.protocol.PadConfig
import com.dc2droid.protocol.PadMapper
import com.dc2droid.protocol.PadState
import com.dc2droid.protocol.Session
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** What the screen shows. */
data class UiState(
    val link: AccessoryLink.State = AccessoryLink.State.CLOSED,
    val lcd: BooleanArray? = null,
    val cardName: String = "",
    val cardNote: String = "",
    val notice: String? = null,
    val noticeAt: Long = 0,
    val status: AdapterStatus? = null,
    val game: GameId? = null,
    val pad: PadConfig = PadConfig(),
    val menu: Boolean = false,
)

/**
 * Owns the link for the life of the process, so it survives the activity
 * being recreated. The frame thread sends the pad 60 times a second, as the
 * PSP sends it every frame: that is also what gives the adapter its turns to send.
 */
class Dc2DroidApp : Application(), Session.Events {
    lateinit var store: FileCardStore
    lateinit var session: Session
    lateinit var link: AccessoryLink
    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui

    @Volatile var pad = PadState()
    private var frameThread: Thread? = null

    override fun onCreate() {
        super.onCreate()
        store = FileCardStore(this)
        val prefs = getSharedPreferences("pad", Context.MODE_PRIVATE)
        _ui.update { it.copy(pad = PadConfig(swapFaceButtons = prefs.getBoolean("swap", false))) }
        session = Session(send = { link.write(it) }, store = store, events = this)
        link = AccessoryLink(getSystemService(UsbManager::class.java), session) { st -> _ui.update { it.copy(link = st) } }
        _ui.update { it.copy(cardName = session.cardName) }
        startFrames()
    }

    fun open(acc: UsbAccessory): Boolean = link.open(acc)

    fun setPadConfig(c: PadConfig) {
        getSharedPreferences("pad", Context.MODE_PRIVATE).edit().putBoolean("swap", c.swapFaceButtons).apply()
        _ui.update { it.copy(pad = c) }
    }

    fun setMenu(open: Boolean) = _ui.update { it.copy(menu = open) }

    private fun startFrames() {
        frameThread = Thread({
            val period = 1_000_000_000L / 60
            var next = System.nanoTime()
            while (true) {
                val ui = _ui.value
                // the menu holds the pad: the Dreamcast sees nothing pressed meanwhile
                val input = if (ui.menu) PadMapper.map(PadState(), ui.pad) else PadMapper.map(pad, ui.pad)
                runCatching { session.tick(input) }
                if (ui.cardName != session.cardName) _ui.update { it.copy(cardName = session.cardName) }
                next += period
                val wait = next - System.nanoTime()
                if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt()) else next = System.nanoTime()
            }
        }, "dc2droid-frames").apply { isDaemon = true; priority = Thread.MAX_PRIORITY; start() }
    }

    // Session.Events (reader and frame threads)
    override fun lcd(dots: BooleanArray) = _ui.update { it.copy(lcd = dots) }
    override fun status(s: AdapterStatus) = _ui.update { it.copy(status = s) }
    override fun notice(text: String) = _ui.update { it.copy(notice = text, noticeAt = System.currentTimeMillis()) }
    override fun gameId(g: GameId) = _ui.update { it.copy(game = g) }
    override fun cardNote(text: String) = _ui.update { it.copy(cardNote = text) }
}
