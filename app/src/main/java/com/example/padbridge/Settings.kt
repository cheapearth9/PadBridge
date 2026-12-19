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

    /** remap[input] = output button index (see GamepadState.NAMES). */
    fun remap(c: Context): IntArray {
        val out = IntArray(GamepadState.COUNT) { it }
        val parts = prefs(c).getString("remap", null)?.split(",") ?: return out
        if (parts.size == GamepadState.COUNT) {
            parts.forEachIndexed { i, s ->
                out[i] = (s.toIntOrNull() ?: i).coerceIn(0, GamepadState.COUNT - 1)
            }
        }
        return out
    }

    fun setRemap(c: Context, map: IntArray) {
        prefs(c).edit().putString("remap", map.joinToString(",")).apply()
    }

    fun rootId(c: Context): Int = prefs(c).getInt("rootId", 0)

    fun setRootId(c: Context, i: Int) {
        prefs(c).edit().putInt("rootId", i).apply()
    }

    /** 4-digit PIN for the Wi-Fi host, generated once. */
    fun hostPin(c: Context): Int {
        val p = prefs(c)
        var v = p.getInt("hostPin", 0)
        if (v == 0) {
            v = (1000..9999).random()
            p.edit().putInt("hostPin", v).apply()
        }
        return v
    }
}
