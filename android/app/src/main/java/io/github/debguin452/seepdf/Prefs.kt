package io.github.debguin452.seepdf

import android.content.Context

enum class Option(val title: String, vararg val labels: String) {
    THEME("App theme", "System", "Light", "Dark"),
    PAGES("Page colours", "Original", "Night", "Sepia"),
    BACKGROUND("Background", "Grey", "Black", "White"),
    GAP("Page spacing", "Small", "None", "Large"),
    FIT("Open as", "Fit width", "Fit page"),
    DOUBLE_TAP("Double-tap zoom", "2.5×", "2×", "3×"),
    MAX_ZOOM("Maximum zoom", "8×", "5×", "12×"),
    QUALITY("Render quality", "Standard", "High"),
    ORIENTATION("Orientation", "Auto", "Portrait", "Landscape"),
    AWAKE("Keep screen on", "Off", "On"),
    VOLUME("Volume keys scroll", "Off", "On"),
    RESUME("Resume last page", "On", "Off"),
    NUMBER("Show page number", "On", "Off"),
    IMMERSIVE("Tap for full screen", "On", "Off")
}

class Prefs(context: Context) {
    val store = context.getSharedPreferences("seepdf", Context.MODE_PRIVATE)
    operator fun get(option: Option) = store.getInt(option.name, 0)
    operator fun set(option: Option, value: Int) = store.edit().putInt(option.name, value).apply()

    var recent: List<String>
        get() = store.getString("recent", "")!!.lines().filter { it.isNotEmpty() }
        set(value) = store.edit().putString("recent", value.take(10).joinToString("\n")).apply()
}
