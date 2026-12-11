package com.example.padbridge

import kotlin.math.roundToInt

/** What the phone pretends to be. Each profile has its own HID descriptor and report layout. */
enum class HidProfile(val label: String, val blurb: String, val descriptor: ByteArray) {
    GENERIC(
        "Generic gamepad",
        "Plain HID gamepad: 16 buttons, hat, 2 sticks, 2 triggers.",
        HidDescriptors.GENERIC
    ),
    XBOX(
        "Xbox (One S / 360 layout)",
        "Xbox One S Bluetooth report layout: A B X Y, LB RB, View/Menu, 16-bit sticks, 10-bit triggers. " +
            "The Xbox 360 pad has no Bluetooth, so the One S layout is the closest thing iOS supports.",
        HidDescriptors.XBOX
    ),
    DS4(
        "DualShock 4 / DualSense",
        "PlayStation basic Bluetooth report (Cross, Circle, Square, Triangle, Share/Create, Options, PS). " +
            "DualShock 4 and DualSense share this layout in basic mode.",
        HidDescriptors.DS4
    ),
    KEYBOARD(
        "Keyboard (WASD)",
        "Left stick = WASD, d-pad = arrows, A=Space, B=Enter, X=E, Y=Q, L1=Z, R1=X, Start=Esc, Select=Tab.",
        HidDescriptors.KEYBOARD
    );

    val reportId: Int get() = 1

    fun neutralReport(): ByteArray = build(GamepadState())

    fun build(s: GamepadState): ByteArray = when (this) {
        GENERIC -> generic(s)
        XBOX -> xbox(s)
        DS4 -> ds4(s)
        KEYBOARD -> keyboard(s)
    }

    private fun axis8(v: Float) = ((v + 1f) * 127.5f).roundToInt().coerceIn(0, 255).toByte()
    private fun trig8(v: Float) = (v * 255f).roundToInt().coerceIn(0, 255).toByte()

    private fun generic(s: GamepadState) = byteArrayOf(
        (s.buttons and 0xFF).toByte(),
        ((s.buttons shr 8) and 0xFF).toByte(),
        s.hat.toByte(),
        axis8(s.lx), axis8(s.ly), axis8(s.rx), axis8(s.ry),
        trig8(s.ltValue), trig8(s.rtValue),
    )

    private fun put16(out: ByteArray, off: Int, v: Int) {
        out[off] = (v and 0xFF).toByte()
        out[off + 1] = ((v shr 8) and 0xFF).toByte()
    }

    private fun xbox(s: GamepadState): ByteArray {
        val out = ByteArray(16)
        fun axis16(v: Float) = ((v + 1f) * 32767.5f).roundToInt().coerceIn(0, 65535)
        put16(out, 0, axis16(s.lx))
        put16(out, 2, axis16(s.ly))
        put16(out, 4, axis16(s.rx))
        put16(out, 6, axis16(s.ry))
        put16(out, 8, (s.ltValue * 1023f).roundToInt().coerceIn(0, 1023))
        put16(out, 10, (s.rtValue * 1023f).roundToInt().coerceIn(0, 1023))
        out[12] = (if (s.hat == 8) 0 else s.hat + 1).toByte()
        var b = 0
        for ((from, to) in XBOX_BUTTONS) if (s.pressed(from)) b = b or (1 shl to)
        put16(out, 13, b)
        out[15] = 0
        return out
    }

    private fun ds4(s: GamepadState): ByteArray {
        val out = ByteArray(9)
        out[0] = axis8(s.lx); out[1] = axis8(s.ly); out[2] = axis8(s.rx); out[3] = axis8(s.ry)
        var face = 0 // bit0 Square, 1 Cross, 2 Circle, 3 Triangle
        if (s.pressed(2)) face = face or 1
        if (s.pressed(0)) face = face or 2
        if (s.pressed(1)) face = face or 4
        if (s.pressed(3)) face = face or 8
        out[4] = (s.hat or (face shl 4)).toByte()
        var b2 = 0 // L1 R1 L2 R2 Share Options L3 R3
        for ((i, from) in intArrayOf(4, 5, 6, 7, 8, 9, 10, 11).withIndex()) {
            if (s.pressed(from)) b2 = b2 or (1 shl i)
        }
        out[5] = b2.toByte()
        out[6] = (if (s.pressed(12)) 1 else 0).toByte() // PS button
        out[7] = trig8(s.ltValue)
        out[8] = trig8(s.rtValue)
        return out
    }

    private fun keyboard(s: GamepadState): ByteArray {
        val keys = ArrayList<Int>(6)
        if (s.lx < -0.5f) keys += 0x04 // A
        if (s.lx > 0.5f) keys += 0x07  // D
        if (s.ly < -0.5f) keys += 0x1A // W
        if (s.ly > 0.5f) keys += 0x16  // S
        if (s.dirX == 1) keys += 0x4F
        if (s.dirX == -1) keys += 0x50
        if (s.dirY == 1) keys += 0x51
        if (s.dirY == -1) keys += 0x52
        if (s.pressed(0)) keys += 0x2C // Space
        if (s.pressed(1)) keys += 0x28 // Enter
        if (s.pressed(2)) keys += 0x08 // E
        if (s.pressed(3)) keys += 0x14 // Q
        if (s.pressed(4)) keys += 0x1D // Z
        if (s.pressed(5)) keys += 0x1B // X
        if (s.pressed(9)) keys += 0x29 // Esc
        if (s.pressed(8)) keys += 0x2B // Tab
        val out = ByteArray(8)
        keys.take(6).forEachIndexed { i, k -> out[2 + i] = k.toByte() }
        return out
    }

    private companion object {
        /** canonical button bit -> Xbox One S button bit */
        val XBOX_BUTTONS = listOf(
            0 to 0, 1 to 1, 2 to 3, 3 to 4, 4 to 6, 5 to 7,
            8 to 10, 9 to 11, 12 to 12, 10 to 13, 11 to 14
        )
    }
}
