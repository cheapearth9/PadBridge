package com.example.padbridge

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.max

/**
 * Collects input from any Android-recognised controller (USB, Bluetooth, MFi) in one canonical layout,
 * then applies the user's button remapping.
 *
 * Button indices: 0 A, 1 B, 2 X, 3 Y, 4 L1, 5 R1, 6 L2, 7 R2, 8 Select, 9 Start, 10 L3, 11 R3, 12 Mode.
 */
class GamepadState {
    var deadzone = 0.08f

    /** remap[input] = output button index. Identity by default. */
    var remap = IntArray(COUNT) { it }

    /** Physical buttons currently held (before remapping). */
    var raw = 0; private set
    var lx = 0f; private set
    var ly = 0f; private set
    var rx = 0f; private set
    var ry = 0f; private set
    var lt = 0f; private set
    var rt = 0f; private set

    private var up = false
    private var down = false
    private var left = false
    private var right = false
    private var hatX = 0
    private var hatY = 0
    private var l2Key = false
    private var r2Key = false

    fun rawPressed(i: Int) = raw and (1 shl i) != 0

    /** Buttons after remapping: this is what gets sent to the iDevice. */
    val buttons: Int
        get() {
            var o = 0
            for (i in 0 until COUNT) if (rawPressed(i)) o = o or (1 shl remap[i].coerceIn(0, COUNT - 1))
            return o
        }

    fun pressed(i: Int) = buttons and (1 shl i) != 0

    private fun setRaw(i: Int, on: Boolean) {
        raw = if (on) raw or (1 shl i) else raw and (1 shl i).inv()
    }

    private fun setButton(i: Int, on: Boolean) {
        if (i == 6) l2Key = on
        if (i == 7) r2Key = on
        setRaw(i, on)
    }

    /** Returns true when the key belongs to a gamepad control and was consumed. */
    fun onKey(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN && e.action != KeyEvent.ACTION_UP) return false
        val d = e.action == KeyEvent.ACTION_DOWN
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> up = d
            KeyEvent.KEYCODE_DPAD_DOWN -> down = d
            KeyEvent.KEYCODE_DPAD_LEFT -> left = d
            KeyEvent.KEYCODE_DPAD_RIGHT -> right = d
            else -> {
                val i = indexForKey(e.keyCode)
                if (i < 0) return false
                setButton(i, d)
            }
        }
        return true
    }

    fun onMotion(e: MotionEvent) {
        val dev = InputDevice.getDevice(e.deviceId)
        val hasZ = dev?.getMotionRange(MotionEvent.AXIS_Z, e.source) != null
        lx = dz(e.getAxisValue(MotionEvent.AXIS_X))
        ly = dz(e.getAxisValue(MotionEvent.AXIS_Y))
        if (hasZ) {
            rx = dz(e.getAxisValue(MotionEvent.AXIS_Z))
            ry = dz(e.getAxisValue(MotionEvent.AXIS_RZ))
        } else {
            rx = dz(e.getAxisValue(MotionEvent.AXIS_RX))
            ry = dz(e.getAxisValue(MotionEvent.AXIS_RY))
        }
        lt = max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE))
            .coerceIn(0f, 1f)
        rt = max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
            .coerceIn(0f, 1f)
        hatX = Math.round(e.getAxisValue(MotionEvent.AXIS_HAT_X))
        hatY = Math.round(e.getAxisValue(MotionEvent.AXIS_HAT_Y))
        setRaw(6, lt > 0.5f || l2Key)
        setRaw(7, rt > 0.5f || r2Key)
    }

    private fun dz(v: Float) = if (abs(v) < deadzone) 0f else v.coerceIn(-1f, 1f)

    /** Physical trigger positions (0..1), before remapping. */
    val ltRaw get() = if (l2Key) 1f else lt
    val rtRaw get() = if (r2Key) 1f else rt

    /** Trigger value for an output button: its own analog axis if not remapped away, or 1 if another button maps onto it. */
    private fun trigOut(out: Int, self: Float): Float {
        var v = if (remap[out] == out) self else 0f
        for (i in 0 until COUNT) if (i != out && remap[i] == out && rawPressed(i)) v = 1f
        return v
    }

    val ltValue get() = trigOut(6, ltRaw)
    val rtValue get() = trigOut(7, rtRaw)

    val dirX get() = if (left) -1 else if (right) 1 else hatX
    val dirY get() = if (up) -1 else if (down) 1 else hatY

    /** 0 = up, clockwise to 7 = up-left, 8 = neutral. */
    val hat: Int
        get() {
            val x = dirX
            val y = dirY
            return when {
                y == -1 && x == 0 -> 0
                y == -1 && x == 1 -> 1
                y == 0 && x == 1 -> 2
                y == 1 && x == 1 -> 3
                y == 1 && x == 0 -> 4
                y == 1 && x == -1 -> 5
                y == 0 && x == -1 -> 6
                y == -1 && x == -1 -> 7
                else -> 8
            }
        }

    fun summary(): String =
        "btn=%04X hat=%d L(%.2f,%.2f) R(%.2f,%.2f) LT=%.2f RT=%.2f".format(
            buttons, hat, lx, ly, rx, ry, ltValue, rtValue
        )

    companion object {
        const val COUNT = 13
        val NAMES = listOf("A", "B", "X", "Y", "L1", "R1", "L2", "R2", "Select", "Start", "L3", "R3", "Mode")

        /**
         * Button index for an Android keycode, or -1. Generic pads (e.g. old DirectInput ones) report
         * BUTTON_1..BUTTON_12, which are treated as A B X Y L1 R1 L2 R2 Select Start L3 R3.
         */
        fun indexForKey(code: Int): Int = when (code) {
            KeyEvent.KEYCODE_BUTTON_A -> 0
            KeyEvent.KEYCODE_BUTTON_B -> 1
            KeyEvent.KEYCODE_BUTTON_X -> 2
            KeyEvent.KEYCODE_BUTTON_Y -> 3
            KeyEvent.KEYCODE_BUTTON_L1 -> 4
            KeyEvent.KEYCODE_BUTTON_R1 -> 5
            KeyEvent.KEYCODE_BUTTON_L2 -> 6
            KeyEvent.KEYCODE_BUTTON_R2 -> 7
            KeyEvent.KEYCODE_BUTTON_SELECT -> 8
            KeyEvent.KEYCODE_BUTTON_START -> 9
            KeyEvent.KEYCODE_BUTTON_THUMBL -> 10
            KeyEvent.KEYCODE_BUTTON_THUMBR -> 11
            KeyEvent.KEYCODE_BUTTON_MODE -> 12
            in KeyEvent.KEYCODE_BUTTON_1..KeyEvent.KEYCODE_BUTTON_12 -> code - KeyEvent.KEYCODE_BUTTON_1
            else -> -1
        }
    }
}
