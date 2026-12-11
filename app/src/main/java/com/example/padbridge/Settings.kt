package com.example.padbridge

import android.content.Context

object Settings {
    private fun prefs(c: Context) = c.getSharedPreferences("padbridge", Context.MODE_PRIVATE)

    fun profile(c: Context): HidProfile =
        runCatching { HidProfile.valueOf(prefs(c).getString("profile", null) ?: "") }
            .getOrDefault(HidProfile.GENERIC)

    fun setProfile(c: Context, p: HidProfile) {
        prefs(c).edit().putString("profile", p.name).apply()
    }

    /** Stick deadzone in percent, 0..30. */
    fun deadzone(c: Context): Int = prefs(c).getInt("deadzone", 8)

    fun setDeadzone(c: Context, pct: Int) {
        prefs(c).edit().putInt("deadzone", pct.coerceIn(0, 30)).apply()
    }
}
