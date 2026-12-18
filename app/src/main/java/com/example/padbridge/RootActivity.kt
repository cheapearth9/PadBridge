package com.example.padbridge

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView

class RootActivity : Activity() {

    private var selected = 0
    private val cards = ArrayList<LinearLayout>()
    private lateinit var rootStatus: TextView
    private lateinit var out: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        styleWindow()
        selected = Settings.rootId(this).coerceIn(0, Root.IDS.size - 1)

        val col = page()
        col.put(tv("Root: Bluetooth ID", 28f, bold = true))
        col.put(
            tv(
                "iOS only exposes a Bluetooth HID device as a game controller if it reports the ID of a " +
                    "known controller. This changes the ID this phone reports. Needs Magisk root.",
                14f, Ui.MUTED
            ), top = 4
        )
        rootStatus = tv("Checking root...", 14f, Ui.MUTED)
        col.put(rootStatus, top = 10)

        Root.IDS.forEachIndexed { i, id ->
            val c = card()
            c.put(tv(id.label, 17f, bold = true))
            c.put(tv("%04X:%04X  \u2022  %s".format(id.vid, id.pid, id.hint), 13f, Ui.MUTED), top = 4)
            c.setOnClickListener { select(i) }
            cards += c
            col.put(c, top = 10)
        }
        select(selected)

        col.put(button("Apply now (restarts Bluetooth)") {
            run("Applying ${Root.IDS[selected].label}") { Root.apply(Root.IDS[selected]) + AFTER }
        }, top = 16)
        col.put(button("Make permanent (Magisk module)", false) {
            run("Writing module") { Root.makePermanent(Root.IDS[selected]) }
        }, top = 8)
        col.put(button("Remove permanent module", false) {
            run("Removing module") { Root.removePermanent() }
        }, top = 8)
        col.put(button("Reset to phone default", false) {
            run("Resetting") { Root.reset() + AFTER }
        }, top = 8)

        out = tv("", 12f, Ui.MUTED).apply { typeface = Typeface.MONOSPACE }
        col.put(out, top = 16)
        setContentView(screen(col))

        Thread {
            val ok = Root.available()
            runOnUiThread {
                rootStatus.text = if (ok) "Root: available" else "Root: not available (grant Pad Bridge root in Magisk)"
            }
        }.start()
    }

    private fun select(i: Int) {
        selected = i
        Settings.setRootId(this, i)
        cards.forEachIndexed { k, c -> c.background = rounded(Ui.CARD, 16, if (k == i) Ui.ACCENT else 0) }
    }

    private fun run(label: String, block: () -> String) {
        out.text = "$label..."
        Thread {
            val r = block()
            runOnUiThread { out.text = "$label\n$r" }
        }.start()
    }

    private companion object {
        const val AFTER = "\n\nNow Forget this phone in the iPhone/iPad Bluetooth settings, pair it again, " +
            "and connect. The ID is only read when Bluetooth starts."
    }
}
