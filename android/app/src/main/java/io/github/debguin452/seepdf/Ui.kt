package io.github.debguin452.seepdf

import android.app.Activity
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView

class Ui(private val activity: Activity, prefs: Prefs) {
    private val choice = prefs[Option.THEME]
    private val night = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val dark = choice == 1 || (choice == 2 && night)
    val theme = if (dark) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar
    val accent = 0xFFFACC15.toInt()
    val onAccent = 0xFF171717.toInt()
    val paper = if (dark) 0xFF262626.toInt() else 0xFFFFFFFF.toInt()
    val soft = if (dark) 0xFF1F1F1F.toInt() else 0xFFF5F5F5.toInt()
    val ink = if (dark) 0xFFF5F5F5.toInt() else 0xFF171717.toInt()
    val muted = if (dark) 0xFFA3A3A3.toInt() else 0xFF737373.toInt()

    fun dp(n: Int) = (n * activity.resources.displayMetrics.density).toInt()

    fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun ripple(color: Int, radius: Int) = RippleDrawable(
        ColorStateList.valueOf(if (dark) 0x33FFFFFF else 0x22000000), shape(color, radius), shape(0xFFFFFFFF.toInt(), radius)
    )

    fun label(value: String, size: Float, color: Int = ink, bold: Boolean = false) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun icon(res: Int, name: String, tint: Int = ink, action: (View) -> Unit) = ImageButton(activity).apply {
        setImageResource(res)
        setColorFilter(tint)
        background = RippleDrawable(ColorStateList.valueOf(if (dark) 0x33FFFFFF else 0x22000000), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()) })
        contentDescription = name
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener(action)
    }

    fun pill(text: String, res: Int, primary: Boolean, action: () -> Unit) = label(text, 14f, if (primary) onAccent else ink, true).apply {
        val color = if (primary) onAccent else ink
        gravity = Gravity.CENTER
        compoundDrawablePadding = dp(8)
        setCompoundDrawablesRelativeWithIntrinsicBounds(res, 0, 0, 0)
        compoundDrawableTintList = android.content.res.ColorStateList.valueOf(color)
        background = ripple(if (primary) accent else soft, 99)
        setPadding(dp(18), dp(11), dp(18), dp(11))
        setOnClickListener { action() }
    }

    fun pageFilter(mode: Int): android.graphics.ColorFilter? = when (mode) {
        1 -> android.graphics.ColorMatrixColorFilter(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))
        2 -> android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setScale(1f, 0.93f, 0.8f, 1f) })
        else -> null
    }

    @Suppress("DEPRECATION")
    fun system() {
        activity.window.statusBarColor = paper
        activity.window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
    }
}
