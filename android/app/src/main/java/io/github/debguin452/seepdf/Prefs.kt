package io.github.debguin452.seepdf

import android.content.Context

enum class Option(val title: String, vararg val labels: String, val initial: Int = 0) {
    THEME("Theme", "Light", "Dark", "System", initial = 2),
    MODE("Page turning", "Scroll", "Slide", "Book"),
    SOUND("Page sound", "On", "Off"),
    FIT("Zoom", "Fit width", "Fit page", "Actual"),
    AWAKE("Keep screen awake", "Off", "On"),
    PAGES("Page colours", "Original", "Night", "Sepia"),
    BACKGROUND("Background", "Auto", "Black", "White"),
    GAP("Page spacing", "Small", "None", "Large"),
    DOUBLE_TAP("Double-tap zoom", "2.5×", "2×", "3×"),
    MAX_ZOOM("Maximum zoom", "8×", "5×", "12×"),
    QUALITY("Render quality", "Standard", "High"),
    ORIENTATION("Orientation", "Auto", "Portrait", "Landscape"),
    VOLUME("Volume keys scroll", "Off", "On"),
    RESUME("Resume last page", "On", "Off"),
    NUMBER("Page number", "On", "Off"),
    IMMERSIVE("Tap hides bars", "On", "Off"),
    UPDATES("Check for updates", "On", "Off")
}

class Prefs(context: Context) {
    val store = context.getSharedPreferences("seepdf", Context.MODE_PRIVATE)
    operator fun get(option: Option) = store.getInt(option.name, option.initial)
    operator fun set(option: Option, value: Int) = store.edit().putInt(option.name, value).apply()

    var recent: List<String>
        get() = store.getString("recent", "")!!.lines().filter { it.isNotEmpty() }
        set(value) = store.edit().putString("recent", value.take(10).joinToString("\n")).apply()
}
