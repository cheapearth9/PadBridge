package com.example.padbridge

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.SeekBar

class SettingsActivity : Activity() {

    private val cards = HashMap<HidProfile, LinearLayout>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        styleWindow()

        val col = page()
        col.put(tv("Settings", 28f, bold = true))
        col.put(tv("What the iPhone / iPad sees", 14f, Ui.MUTED), top = 2)

        HidProfile.values().forEach { p ->
            val c = card()
            c.put(tv(p.label, 17f, bold = true))
            c.put(tv(p.blurb, 13f, Ui.MUTED), top = 4)
            c.setOnClickListener { select(p) }
            cards[p] = c
            col.put(c, top = 10)
        }
        select(Settings.profile(this), save = false)

        col.put(
            tv(
                "After changing the profile, Forget this phone in the iPhone/iPad Bluetooth settings " +
                    "and pair it again, otherwise iOS keeps using the old layout.",
                13f, Ui.MUTED
            ), top = 12
        )

        val dz = card()
        val dzLabel = tv("Stick deadzone: ${Settings.deadzone(this)}%", 16f, bold = true)
        dz.put(dzLabel)
        dz.put(SeekBar(this).apply {
            max = 30
            progress = Settings.deadzone(this@SettingsActivity)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    Settings.setDeadzone(this@SettingsActivity, p)
                    dzLabel.text = "Stick deadzone: $p%"
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }, top = 8)
        col.put(dz, top = 16)

        col.put(button("Button mapping") {
            startActivity(Intent(this, RemapActivity::class.java))
        }, top = 16)
        col.put(button("Root: Bluetooth ID spoof", false) {
            startActivity(Intent(this, RootActivity::class.java))
        }, top = 8)

        setContentView(screen(col))
    }

    private fun select(p: HidProfile, save: Boolean = true) {
        if (save) Settings.setProfile(this, p)
        cards.forEach { (k, v) -> v.background = rounded(Ui.CARD, 16, if (k == p) Ui.ACCENT else 0) }
    }
}
