package io.github.debguin452.seepdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

class Scrubber(context: Context, private val accent: Int, private val track: Int, private val textColor: Int) : View(context) {
    var onSeek: (Int) -> Unit = {}
    var count = 0
    var page = 0
        set(value) {
            if (!dragging) field = value
            wake()
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private var dragging = false
    private val fade = Runnable { animate().alpha(0.3f).setDuration(400).start() }

    init {
        alpha = 0.3f
    }

    private fun wake() {
        removeCallbacks(fade)
        animate().alpha(1f).setDuration(120).start()
        if (!dragging) postDelayed(fade, 1400)
    }

    private val pad get() = 22 * density

    private fun thumbY() = pad + (if (count > 1) page.toFloat() / (count - 1) else 0f) * (height - pad * 2)

    override fun onDraw(canvas: Canvas) {
        if (count < 2) return
        val x = width - 14 * density
        paint.color = track
        paint.strokeWidth = 3 * density
        canvas.drawLine(x, pad, x, height - pad, paint)
        paint.color = accent
        paint.alpha = if (dragging) 255 else 200
        canvas.drawCircle(x, thumbY(), (if (dragging) 13 else 9) * density, paint)
        if (dragging) {
            paint.alpha = 255
            paint.textSize = 15 * density
            canvas.drawRoundRect(x - 98 * density, thumbY() - 18 * density, x - 28 * density, thumbY() + 18 * density, 18 * density, 18 * density, paint)
            paint.color = textColor
            canvas.drawText("${page + 1} / $count", x - 63 * density, thumbY() + 5 * density, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (count < 2) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.x < width - 40 * density || kotlin.math.abs(event.y - thumbY()) > 30 * density) return false
                dragging = true
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                wake()
            }
        }
        if (dragging) {
            val fraction = ((event.y - pad) / max(1f, height - pad * 2)).coerceIn(0f, 1f)
            val target = (fraction * (count - 1)).roundToInt()
            if (target != page) {
                page = target
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onSeek(target)
            }
        }
        invalidate()
        return true
    }
}
