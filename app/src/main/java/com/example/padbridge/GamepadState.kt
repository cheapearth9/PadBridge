package com.example.padbridge

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.max

/**
 * Collects input from any Android-recognised controller (USB, Bluetooth, MFi) in one canonical layout.
 * Button bits: 0 A, 1 B, 2 X, 3 Y, 4 L1, 5 R1, 6 L2, 7 R2, 8 Select, 9 Start, 10 L3, 11 R3, 12 Mode.
 */
class GamepadState {
    var deadzone = 0.08f

    var buttons = 0; private set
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

    fun pressed(i: Int) = buttons and (1 shl i) != 0

    private fun bit(i: Int, on: Boolean) {
        buttons = if (on) buttons or (1 shl i) else buttons and (1 shl i).inv()
    }

    /** Returns true when the key belongs to a gamepad control and was consumed. */
    fun onKey(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN && e.action != KeyEvent.ACTION_UP) return false
        val d = e.action == KeyEvent.ACTION_DOWN
        when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> bit(0, d)
            KeyEvent.KEYCODE_BUTTON_B -> bit(1, d)
            KeyEvent.KEYCODE_BUTTON_X -> bit(2, d)
            KeyEvent.KEYCODE_BUTTON_Y -> bit(3, d)
            KeyEvent.KEYCODE_BUTTON_L1 -> bit(4, d)
            KeyEvent.KEYCODE_BUTTON_R1 -> bit(5, d)
            KeyEvent.KEYCODE_BUTTON_L2 -> { l2Key = d; bit(6, d) }
            KeyEvent.KEYCODE_BUTTON_R2 -> { r2Key = d; bit(7, d) }
            KeyEvent.KEYCODE_BUTTON_SELECT -> bit(8, d)
            KeyEvent.KEYCODE_BUTTON_START -> bit(9, d)
            KeyEvent.KEYCODE_BUTTON_THUMBL -> bit(10, d)
            KeyEvent.KEYCODE_BUTTON_THUMBR -> bit(11, d)
            KeyEvent.KEYCODE_BUTTON_MODE -> bit(12, d)
            KeyEvent.KEYCODE_DPAD_UP -> up = d
            KeyEvent.KEYCODE_DPAD_DOWN -> down = d
            KeyEvent.KEYCODE_DPAD_LEFT -> left = d
            KeyEvent.KEYCODE_DPAD_RIGHT -> right = d
            else -> return false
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
        bit(6, lt > 0.5f || l2Key)
        bit(7, rt > 0.5f || r2Key)
    }

    private fun dz(v: Float) = if (abs(v) < deadzone) 0f else v.coerceIn(-1f, 1f)

    /** Trigger value 0..1, honouring digital-only triggers. */
    val ltValue get() = if (l2Key) 1f else lt
    val rtValue get() = if (r2Key) 1f else rt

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
}
