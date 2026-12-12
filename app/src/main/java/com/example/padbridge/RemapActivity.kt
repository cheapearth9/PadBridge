package com.example.padbridge

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner

class RemapActivity : Activity() {

    private lateinit var map: IntArray
    private lateinit var scroll: ScrollView
    private val rows = ArrayList<LinearLayout>()
    private val spinners = ArrayList<Spinner>()
    private var suppress = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        styleWindow()
        map = Settings.remap(this)

        val col = page()
        col.put(tv("Button mapping", 28f, bold = true))
        col.put(
            tv(
                "Press a button on your controller to jump to it, then choose what it should act as. " +
                    "Example: set B to A and A to B to swap them.",
                14f, Ui.MUTED
            ), top = 4
        )

        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        presets.put(button("Swap A / B", false) { swap(0, 1) }, weight = 1f)
        presets.put(button("Swap X / Y", false) { swap(2, 3) }, left = 8, weight = 1f)
        presets.put(button("Reset", false) { apply(IntArray(GamepadState.COUNT) { it }) }, left = 8, weight = 1f)
        col.put(presets, top = 16)

        GamepadState.NAMES.forEachIndexed { i, name ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(Ui.CARD)
                setPadding(dp(16), dp(10), dp(12), dp(10))
            }
            row.put(tv("$name acts as", 17f, bold = true), weight = 1f)
            val sp = Spinner(this).apply {
                adapter = ArrayAdapter(
                    this@RemapActivity, android.R.layout.simple_spinner_dropdown_item, GamepadState.NAMES
                )
                background = rounded(Ui.CARD2, 10)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setSelection(map[i])
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        if (suppress || map[i] == pos) return
                        map[i] = pos
                        Settings.setRemap(this@RemapActivity, map)
                    }
                    override fun onNothingSelected(p: AdapterView<*>?) {}
                }
            }
            row.put(sp, width = dp(130))
            rows += row
            spinners += sp
            col.put(row, top = 8)
        }
        col.put(tv("Triggers keep their analog range when mapped to themselves; remapped triggers act as plain buttons.", 12f, Ui.MUTED), top = 16)

        scroll = screen(col)
        setContentView(scroll)
    }

    private fun apply(newMap: IntArray) {
        map = newMap.copyOf()
        suppress = true
        spinners.forEachIndexed { i, s -> s.setSelection(map[i]) }
        suppress = false
        Settings.setRemap(this, map)
    }

    private fun swap(a: Int, b: Int) {
        val m = map.copyOf()
        m[a] = b
        m[b] = a
        apply(m)
    }

    private fun highlight(i: Int) {
        rows.forEachIndexed { k, r -> r.background = rounded(Ui.CARD, 16, if (k == i) Ui.ACCENT else 0) }
        scroll.post { scroll.smoothScrollTo(0, (rows[i].top - dp(120)).coerceAtLeast(0)) }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val fromPad = e.source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD
        if (fromPad) {
            val i = GamepadState.indexForKey(e.keyCode)
            if (i >= 0) {
                if (e.action == KeyEvent.ACTION_DOWN) highlight(i)
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }
}
