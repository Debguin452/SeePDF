package io.github.debguin452.seepdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class Scrubber(context: Context) : View(context) {
    var onSeek: (Int) -> Unit = {}
    var count = 0
    var page = 0
        set(value) {
            field = value
            if (!dragging) current = value
            wake()
            invalidate()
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
    private var dragging = false
    private var current = 0
    private var bubble = false
    private val fade = Runnable {
        bubble = false
        animate().alpha(0.35f).setDuration(400).start()
        invalidate()
    }

    init {
        alpha = 0.35f
        contentDescription = "Page slider"
    }

    private fun wake() {
        removeCallbacks(fade)
        bubble = true
        animate().alpha(1f).setDuration(120).start()
        if (!dragging) postDelayed(fade, 900)
    }

    private val pad get() = 44 * density

    private fun thumbY() = pad + (if (count > 1) current.toFloat() / (count - 1) else 0f) * (height - pad * 2)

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
            canvas.drawLine(cx - s, base + sign * s / 2 * -1, cx, base + sign * s / 2, stroke)
            canvas.drawLine(cx, base + sign * s / 2, cx + s, base + sign * s / 2 * -1, stroke)
        }
        if (dragging || bubble) {
            val label = "${current + 1} / $count"
            val bw = text.measureText(label) + 28 * density
            val right = w - 50 * density
            canvas.drawRoundRect(RectF(right - bw, y - 19 * density, right, y + 19 * density), 19 * density, 19 * density, fill)
            canvas.drawText(label, right - bw / 2, y + 5 * density, text)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (count < 2) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.x < width - 56 * density || abs(event.y - thumbY()) > 44 * density) return false
                dragging = true
                parent.requestDisallowInterceptTouchEvent(true)
                wake()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                wake()
            }
        }
        if (dragging) {
            val fraction = ((event.y - pad) / max(1f, height - pad * 2)).coerceIn(0f, 1f)
            val target = (fraction * (count - 1)).roundToInt()
            if (target != current) {
                current = target
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onSeek(target)
            }
        }
        invalidate()
        return true
    }
}
