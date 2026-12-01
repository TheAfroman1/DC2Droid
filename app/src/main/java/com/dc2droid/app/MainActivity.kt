package com.dc2droid.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dc2droid.protocol.PadState
import com.dc2droid.protocol.Protocol

class MainActivity : ComponentActivity() {
    private val app get() = application as Dc2DroidApp
    private val usb by lazy { getSystemService(UsbManager::class.java) }

    // the controller as the handheld's events leave it
    private val held = HashSet<Int>()
    private var axes = PadState()

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val acc = IntentCompat.getParcelableExtra(i, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
            when (i.action) {
                ACTION_PERMISSION -> if (acc != null && i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) app.open(acc)
                UsbManager.ACTION_USB_ACCESSORY_DETACHED -> app.link.close()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        ContextCompat.registerReceiver(
            this, usbReceiver,
            IntentFilter().apply { addAction(ACTION_PERMISSION); addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        setContent { Screen(app) }
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        findAccessory()
    }

    override fun onDestroy() {
        unregisterReceiver(usbReceiver)
        super.onDestroy()
    }

    /** Opened by the system for the adapter: permission comes with the intent. */
    private fun handle(i: Intent?) {
        if (i?.action != UsbManager.ACTION_USB_ACCESSORY_ATTACHED) return
        IntentCompat.getParcelableExtra(i, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)?.let { app.open(it) }
    }

    /** Started by hand with the adapter already plugged in. */
    private fun findAccessory() {
        if (app.link.accessory != null) return
        val acc = usb.accessoryList?.firstOrNull { it.manufacturer == "PSP2DC" } ?: return
        if (usb.hasPermission(acc)) { app.open(acc); return }
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(this, 0, Intent(ACTION_PERMISSION).setPackage(packageName), flags)
        usb.requestPermission(acc, pi)
    }

    // ---- the controller ----

    private fun isPad(e: android.view.InputEvent) =
        (e.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (e.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (e.source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (!isPad(e) && !KeyEvent.isGamepadButton(e.keyCode)) return super.dispatchKeyEvent(e)
        val code = e.keyCode
        if (e.repeatCount > 0) return true
        when (e.action) {
            KeyEvent.ACTION_DOWN -> {
                held += code
                // SELECT (the PSP's menu button) opens and closes the menu
                if (code == KeyEvent.KEYCODE_BUTTON_SELECT) app.setMenu(!app.ui.value.menu)
                else if (app.ui.value.menu && code == KeyEvent.KEYCODE_BUTTON_X) {
                    val c = app.ui.value.pad
                    app.setPadConfig(c.copy(swapFaceButtons = !c.swapFaceButtons))
                } else if (app.ui.value.menu && (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK)) {
                    app.setMenu(false)
                }
            }
            KeyEvent.ACTION_UP -> held -= code
        }
        publish()
        return true
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (!isPad(e) || e.action != MotionEvent.ACTION_MOVE) return super.dispatchGenericMotionEvent(e)
        axes = axes.copy(
            stickX = e.getAxisValue(MotionEvent.AXIS_X),
            stickY = e.getAxisValue(MotionEvent.AXIS_Y),
            hatX = e.getAxisValue(MotionEvent.AXIS_HAT_X),
            hatY = e.getAxisValue(MotionEvent.AXIS_HAT_Y),
            l2 = maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)),
            r2 = maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)),
        )
        publish()
        return true
    }

    private fun publish() {
        fun h(k: Int) = k in held
        app.pad = axes.copy(
            a = h(KeyEvent.KEYCODE_BUTTON_A), b = h(KeyEvent.KEYCODE_BUTTON_B),
            x = h(KeyEvent.KEYCODE_BUTTON_X), y = h(KeyEvent.KEYCODE_BUTTON_Y),
            start = h(KeyEvent.KEYCODE_BUTTON_START),
            up = h(KeyEvent.KEYCODE_DPAD_UP), down = h(KeyEvent.KEYCODE_DPAD_DOWN),
            left = h(KeyEvent.KEYCODE_DPAD_LEFT), right = h(KeyEvent.KEYCODE_DPAD_RIGHT),
            l1 = h(KeyEvent.KEYCODE_BUTTON_L1), r1 = h(KeyEvent.KEYCODE_BUTTON_R1),
            // digital L2/R2 on handhelds that report them as keys
            l2 = if (h(KeyEvent.KEYCODE_BUTTON_L2)) 1f else axes.l2,
            r2 = if (h(KeyEvent.KEYCODE_BUTTON_R2)) 1f else axes.r2,
        )
    }

    companion object { const val ACTION_PERMISSION = "com.dc2droid.app.USB_PERMISSION" }
}

private val Paper = Color(0xFF9DB8A0)
private val Ink = Color(0xFF14261A)
private val Frame = Color(0xFF2A2F3A)

@Composable
private fun Screen(app: Dc2DroidApp) {
    val ui by app.ui.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Vmu(ui.lcd, Modifier.aspectRatio(Protocol.LCD_WIDTH / Protocol.LCD_HEIGHT.toFloat()))
            }
            StatusLine(ui)
        }
        if (ui.menu) Menu(ui)
    }
}

/** The VMU's 48 x 32 dots, as large as the screen allows. */
@Composable
private fun Vmu(dots: BooleanArray?, modifier: Modifier) {
    Canvas(modifier.background(Frame).padding(8.dp)) {
        drawRect(Paper)
        if (dots == null) return@Canvas
        val dw = size.width / Protocol.LCD_WIDTH
        val dh = size.height / Protocol.LCD_HEIGHT
        val gap = if (dw >= 6f) 1f else 0f
        for (y in 0 until Protocol.LCD_HEIGHT) for (x in 0 until Protocol.LCD_WIDTH) {
            if (dots[y * Protocol.LCD_WIDTH + x]) drawRect(Ink, Offset(x * dw, y * dh), Size(dw - gap, dh - gap))
        }
    }
}

@Composable
private fun StatusLine(ui: UiState) {
    val link = when (ui.link) {
        AccessoryLink.State.CLOSED -> "No adapter: plug it in"
        AccessoryLink.State.WAITING_FOR_SYNC -> "Cable in, waiting for the adapter"
        AccessoryLink.State.CONNECTED -> "Connected"
    }
    val notice = ui.notice?.takeIf { System.currentTimeMillis() - ui.noticeAt < 3000 }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(link, color = Color.LightGray, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
        Text(ui.game?.let { it.name.ifEmpty { it.id } } ?: "", color = Color.Gray, fontSize = 14.sp)
        Text(notice ?: "${ui.cardName}: ${ui.cardNote}", color = Color.LightGray, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun Menu(ui: UiState) {
    Box(Modifier.fillMaxSize().background(Color(0xCC000000)), contentAlignment = Alignment.Center) {
        Column(Modifier.background(Frame).padding(24.dp).width(420.dp)) {
            Text("DC2Droid", color = Color.White, fontSize = 22.sp)
            Spacer(Modifier.padding(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Swap A/B and X/Y (press X)", color = Color.White, modifier = Modifier.weight(1f))
                Switch(checked = ui.pad.swapFaceButtons, onCheckedChange = null)
            }
            Spacer(Modifier.padding(6.dp))
            val st = ui.status
            Text(
                if (st == null) "Adapter: not heard from yet"
                else "Adapter: protocol ${st.version}, up ${st.uptimeMs / 1000} s, card ${if (st.hasCard) "in" else "out"}",
                color = Color.LightGray, fontSize = 13.sp,
            )
            Text("Card: ${ui.cardName} (${ui.cardNote})", color = Color.LightGray, fontSize = 13.sp)
            Spacer(Modifier.padding(6.dp))
            Text("SELECT or B closes the menu. The Dreamcast sees no buttons while it is open.", color = Color.Gray, fontSize = 12.sp)
        }
    }
}
