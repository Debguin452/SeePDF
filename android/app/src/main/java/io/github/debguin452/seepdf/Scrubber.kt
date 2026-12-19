package io.github.debguin452.seepdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max

class Scrubber(context: Context) : View(context) {
    var onDrag: (Float) -> Unit = {}
    var onRelease: () -> Unit = {}
    var label = ""
    var count = 0
    var suppressed = false
        set(value) {
            field = value
            if (value) hide()
        }

    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2303030.toInt() }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 15 * density
        isFakeBoldText = true
    }
    private var fraction = 0f
    private var dragFraction = 0f
    private var dragging = false
    private var bubble = false
    private val fade = Runnable { hide() }
    private val pad get() = 44 * density

    init {
        alpha = 0f
        contentDescription = "Page slider"
    }

    fun sync(value: Float) {
        fraction = value.coerceIn(0f, 1f)
        if (!dragging) wake()
        invalidate()
    }

    private fun wake() {
        if (suppressed || count < 2) return
        removeCallbacks(fade)
        bubble = true
        animate().alpha(1f).setDuration(100).start()
        if (!dragging) postDelayed(fade, 1100)
    }

    private fun hide() {
        removeCallbacks(fade)
        bubble = false
        animate().alpha(0f).setDuration(250).start()
        invalidate()
    }

    private fun thumbY() = pad + (if (dragging) dragFraction else fraction) * (height - pad * 2)

    override fun onDraw(canvas: Canvas) {
        if (count < 2) return
        val y = thumbY()
        val w = width.toFloat()
        val radius = 20 * density
        canvas.drawRoundRect(RectF(w - 40 * density, y - 32 * density, w + radius, y + 32 * density), radius, radius, fill)
        val cx = w - 18 * density
        val s = 6 * density
        for (sign in intArrayOf(-1, 1)) {
            val base = y + sign * 11 * density
            canvas.drawLine(cx - s, base - sign * s / 2, cx, base + sign * s / 2, stroke)
            canvas.drawLine(cx, base + sign * s / 2, cx + s, base - sign * s / 2, stroke)
        }
        if (bubble || dragging) {
            val bw = text.measureText(label) + 28 * density
            val right = w - 50 * density
            canvas.drawRoundRect(RectF(right - bw, y - 19 * density, right, y + 19 * density), 19 * density, 19 * density, fill)
            canvas.drawText(label, right - bw / 2, y + 5 * density, text)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (suppressed || count < 2 || alpha < 0.5f) return false
                if (event.x < width - 56 * density || abs(event.y - thumbY()) > 44 * density) return false
                dragging = true
                dragFraction = fraction
                bubble = true
                removeCallbacks(fade)
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                onRelease()
                wake()
                invalidate()
                return true
            }
        }
        if (!dragging) return false
        dragFraction = ((event.y - pad) / max(1f, height - pad * 2)).coerceIn(0f, 1f)
        onDrag(dragFraction)
        invalidate()
        return true
    }
}
