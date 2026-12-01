package com.dc2droid.protocol

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The handheld's controls, as Android reports them, independent of the Android
 * classes so the mapping is tested on the computer. Axes are -1..1 (sticks) or
 * 0..1 (triggers).
 */
data class PadState(
    val a: Boolean = false, val b: Boolean = false, val x: Boolean = false, val y: Boolean = false,
    val start: Boolean = false,
    val up: Boolean = false, val down: Boolean = false, val left: Boolean = false, val right: Boolean = false,
    val l1: Boolean = false, val r1: Boolean = false,
    val stickX: Float = 0f, val stickY: Float = 0f,
    val hatX: Float = 0f, val hatY: Float = 0f,
    val l2: Float = 0f, val r2: Float = 0f,
)

/** Player choices for the mapping. */
data class PadConfig(
    /** Swap A/B and X/Y, for handhelds whose labels follow Nintendo's layout. */
    val swapFaceButtons: Boolean = false,
    /** L1/R1 press the Dreamcast triggers fully (as the PSP's L and R do). */
    val shouldersAreTriggers: Boolean = true,
    val stickDeadZone: Float = 0.15f,
)

object PadMapper {
    fun map(p: PadState, c: PadConfig = PadConfig()): DcInput {
        var b = 0
        val (fa, fb, fx, fy) = if (c.swapFaceButtons) listOf(p.b, p.a, p.y, p.x) else listOf(p.a, p.b, p.x, p.y)
        if (fa) b = b or Protocol.BTN_A
        if (fb) b = b or Protocol.BTN_B
        if (fx) b = b or Protocol.BTN_X
        if (fy) b = b or Protocol.BTN_Y
        if (p.start) b = b or Protocol.BTN_START
        if (p.up || p.hatY < -0.5f) b = b or Protocol.BTN_UP
        if (p.down || p.hatY > 0.5f) b = b or Protocol.BTN_DOWN
        if (p.left || p.hatX < -0.5f) b = b or Protocol.BTN_LEFT
        if (p.right || p.hatX > 0.5f) b = b or Protocol.BTN_RIGHT
        val tl = maxOf(trigger(p.l2), if (c.shouldersAreTriggers && p.l1) 255 else 0)
        val tr = maxOf(trigger(p.r2), if (c.shouldersAreTriggers && p.r1) 255 else 0)
        return DcInput(b, stick(p.stickX, c.stickDeadZone), stick(p.stickY, c.stickDeadZone), tl, tr)
    }

    /** -1..1 to 0..255, 128 in the dead zone, the travel past it spread over the whole range. */
    fun stick(v: Float, dead: Float): Int {
        if (v.isNaN() || abs(v) < dead) return 128
        val t = ((abs(v) - dead) / (1f - dead)).coerceIn(0f, 1f)
        val out = if (v > 0) 128 + (t * 127).roundToInt() else 128 - (t * 128).roundToInt()
        return out.coerceIn(0, 255)
    }

    fun trigger(v: Float): Int = if (v.isNaN() || v < 0.02f) 0 else (v.coerceAtMost(1f) * 255).roundToInt()
}
