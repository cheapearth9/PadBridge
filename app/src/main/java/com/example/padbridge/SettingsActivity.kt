package com.example.padbridge

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

class SettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 60, 40, 40)
        }
        fun text(s: String, size: Float = 15f) =
            TextView(this).apply { text = s; textSize = size; setPadding(0, 12, 0, 12) }

        col.addView(text("Settings", 26f))
        col.addView(text("Controller profile (what the iPhone/iPad sees)"))

        val info = text("")
        val group = RadioGroup(this)
        val current = Settings.profile(this)
        HidProfile.values().forEach { p ->
            group.addView(RadioButton(this).apply {
                id = p.ordinal + 1000
                text = p.label
                isChecked = p == current
            })
        }
        info.text = current.blurb
        group.setOnCheckedChangeListener { _, id ->
            val p = HidProfile.values()[id - 1000]
            Settings.setProfile(this, p)
            info.text = p.blurb
        }
        col.addView(group)
        col.addView(info)
        col.addView(text(
            "After changing the profile, remove (Forget) this phone in the iPhone/iPad Bluetooth " +
                "settings and pair it again, otherwise iOS keeps using the old layout."
        ))

        val dzLabel = text("Stick deadzone: ${Settings.deadzone(this)}%")
        col.addView(dzLabel)
        col.addView(SeekBar(this).apply {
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
        })
        setContentView(ScrollView(this).apply { addView(col) })
    }
}
