package io.github.debguin452.seepdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The right-edge page scrubber. Two bugs fixed here that made it look
 * broken rather than just unfinished:
 *
 * 1. The view's own canvas was only as wide as the visible track — but
 *    the page-count bubble needs to extend further left than that to be
 *    readable, and a View's onDraw is always clipped to its own bounds.
 *    The view is laid out wider than the track it draws (see
 *    MainActivity), with the touch target still confined to the
 *    rightmost [trackWidth], so the bubble has somewhere to live
 *    without being clipped.
 * 2. ACTION_DOWN used to require the touch to land within 44dp of the
 *    CURRENT thumb position, so grabbing the track anywhere else did
 *    nothing. A scrubber should be grabbable anywhere along its length.
 */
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
    val trackWidth = 56 * density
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
    private var lastDispatch = 0L
    private var lastDispatchedTarget = -1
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
        val right = width.toFloat() // the view's own right edge — the track always hugs this
        val radius = 20 * density
        canvas.drawRoundRect(RectF(right - trackWidth + 16 * density, y - 32 * density, right + radius, y + 32 * density), radius, radius, fill)
        val cx = right - 18 * density
        val arm = 6 * density
        canvas.drawLine(cx - arm, y - 15 * density + arm, cx, y - 15 * density, stroke)
        canvas.drawLine(cx, y - 15 * density, cx + arm, y - 15 * density + arm, stroke)
        canvas.drawLine(cx - arm, y + 15 * density - arm, cx, y + 15 * density, stroke)
        canvas.drawLine(cx, y + 15 * density, cx + arm, y + 15 * density - arm, stroke)
        if (dragging || bubble) {
            val label = "${current + 1} / $count"
            val bw = text.measureText(label) + 28 * density
            val bubbleRight = right - trackWidth + 6 * density
            val bubbleLeft = (bubbleRight - bw).coerceAtLeast(0f) // never draw past our own left edge
            canvas.drawRoundRect(RectF(bubbleLeft, y - 19 * density, bubbleRight, y + 19 * density), 19 * density, 19 * density, fill)
            canvas.drawText(label, (bubbleLeft + bubbleRight) / 2, y + 5 * density, text)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (count < 2) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Grabbable anywhere along the visible track's X range —
                // NOT only near wherever the thumb currently happens to be.
                if (event.x < width - trackWidth) return false
                dragging = true
                parent.requestDisallowInterceptTouchEvent(true)
                wake()
            }
            MotionEvent.ACTION_MOVE -> if (!dragging) return false
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                // Throttling may have swallowed the very last in-between
                // value — make sure the final release position always lands.
                if (lastDispatchedTarget != current) onSeek(current)
                lastDispatchedTarget = -1
                parent.requestDisallowInterceptTouchEvent(false)
                wake()
                invalidate()
                return true
            }
            else -> return false
        }
        val fraction = ((event.y - pad) / max(1f, height - pad * 2)).coerceIn(0f, 1f)
        val target = (fraction * (count - 1)).roundToInt()
        if (target != current) {
            current = target
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            dispatch(target)
        }
        invalidate()
        return true
    }

    /**
     * A fast drag can touch dozens of page indices in under a second.
     * Forwarding every single one of those to the document (which has
     * to kick off real page renders) floods the render queue and makes
     * the page you're actually on wait behind a backlog of pages you've
     * already scrubbed past — the "hangs, pages disappear" bug. Throttle
     * to a sane rate; onTouchEvent's ACTION_UP always flushes the final
     * value even if it was throttled away.
     */
    private fun dispatch(target: Int) {
        val now = SystemClock.uptimeMillis()
        if (now - lastDispatch < 45L && target != 0 && target != count - 1) return
        lastDispatch = now
        lastDispatchedTarget = target
        onSeek(target)
    }
}
