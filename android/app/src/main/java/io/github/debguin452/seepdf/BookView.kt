package io.github.debguin452.seepdf

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.view.View
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.*
import kotlin.random.Random

class BookView(
    context: Context,
    path: String,
    start: Int,
    private val curl: Boolean,
    private val sound: Boolean,
    private val backdrop: Int,
    filter: ColorFilter?
) : View(context) {
    var onPage: (Int, Int) -> Unit = { _, _ -> }
    var onTap: () -> Unit = {}
    var onMotion: (Float, Boolean) -> Unit = { _, _ -> }
    var onProgress: (Float) -> Unit = {}
    var gap = 0f
    var quality = 1f
    var maxZoom = 4f
    var doubleTapZoom = 2.5f
    var page = start
        private set
    var count = 0
        private set

    private val pdf = PdfRenderer(ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY))
    private val worker = Executors.newSingleThreadExecutor()
    private val density = resources.displayMetrics.density
    private var ratios = FloatArray(0)
    private val bitmaps = mutableMapOf<Int, Bitmap>()
    private val loading = mutableSetOf<Int>()
    private val rendered = mutableMapOf<Int, Int>()
    private var sharp: Triple<Int, Float, Bitmap>? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val pagePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { colorFilter = filter }
    private val voice = PaperSound(sound)
    private var lastTime = 0L
    private var pos = 0f
    private var t = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var startPos = 0f
    private var dragging = false
    private var cornerTop = false
    private var yOffset = 0f
    private var motion: ValueAnimator? = null
    private var limitLo = 0f
    private var limitHi = 0f
    private var edgeSwipe = 0f
    private var scrubbing = false
    private val blank = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
    private var peeked = false
    private val tracker = VelocityTracker.obtain()
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private val settle = Runnable { renderSharp() }

    init {
        setBackgroundColor(backdrop)
        count = pdf.pageCount
        page = start.coerceIn(0, max(0, count - 1))
        pos = page.toFloat()
        worker.execute {
            val sizes = FloatArray(count) { pdf.openPage(it).use { p -> p.height.toFloat() / p.width } }
            post {
                ratios = sizes
                onPage(page, count)
                invalidate()
            }
        }
    }

    fun close() {
        removeCallbacks(settle)
        voice.release()
        tracker.recycle()
        worker.execute { pdf.close() }
        worker.shutdown()
    }

    private fun last() = max(0f, (count - 1).toFloat())

    private fun settled() = motion == null && !dragging && !scrubbing && abs(pos - pos.roundToInt()) < 0.002f

    private fun setPos(value: Float) {
        val next = value.coerceIn(0f, last())
        val now = SystemClock.uptimeMillis()
        if (lastTime != 0L && now > lastTime) voice.drive(abs(next - pos) / (now - lastTime) * 1000f)
        lastTime = now
        pos = next
        onProgress(if (last() > 0f) pos / last() else 0f)
        val p = pos.roundToInt()
        if (p != page) {
            page = p
            sharp = null
            onPage(page, count)
        }
        invalidate()
    }

    fun go(index: Int) {
        motion?.cancel()
        motion = null
        zoom = 1f
        panX = 0f
        panY = 0f
        sharp = null
        setPos(index.toFloat())
        page = pos.roundToInt()
        onPage(page, count)
    }

    fun scrub(fraction: Float) {
        motion?.cancel()
        motion = null
        scrubbing = true
        if (zoom != 1f) {
            zoom = 1f
            panX = 0f
            panY = 0f
            sharp = null
        }
        cornerTop = false
        yOffset = -height * 0.1f
        setPos(fraction * last())
    }

    fun endScrub() {
        scrubbing = false
        glide(pos.roundToInt().toFloat(), 0f)
    }

    fun flip(direction: Int) {
        if (zoom != 1f) {
            zoom = 1f
            panX = 0f
            panY = 0f
        }
        cornerTop = false
        yOffset = -height * 0.1f
        glide(PagerMath.step(pos, direction, last().toInt()).toFloat(), 0f)
    }

    private fun glide(target: Float, speed: Float) {
        motion?.cancel()
        val goal = target.coerceIn(0f, last())
        val from = pos
        if (abs(goal - from) < 0.002f) {
            motion = null
            voice.drive(0f)
            return setPos(goal)
        }
        val moves = goal.roundToInt() != from.roundToInt()
        motion = ValueAnimator.ofFloat(from, goal).apply {
            duration = if (moves) (abs(goal - from) * width / max(speed, 1800f) * 1000).toLong().coerceIn(200L, 450L) else PagerMath.settleMs(abs(goal - from))
            interpolator = if (moves) DecelerateInterpolator(1.4f) else PathInterpolator(0.22f, 1f, 0.36f, 1f)
            addUpdateListener { setPos(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    motion = null
                    setPos(goal)
                    voice.drive(0f)
                    if (moves) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        voice.thud(0.5f + speed / 4000f)
                    }
                    changed()
                }
            })
            start()
        }
    }

    private fun peek() {
        if (peeked || !curl || !settled() || zoom != 1f || page + 1 >= count) return
        peeked = true
        cornerTop = false
        yOffset = -height * 0.05f
        val base = page
        motion = ValueAnimator.ofFloat(0f, 0.09f, 0f).apply {
            duration = 900
            addUpdateListener { setPos(base + it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) motion = null
                }
            })
            start()
        }
    }

    fun trim() {
        bitmaps.clear()
        rendered.clear()
        sharp = null
        invalidate()
    }

    fun restyle(backdrop: Int, filter: ColorFilter?) {
        setBackgroundColor(backdrop)
        pagePaint.colorFilter = filter
        invalidate()
    }

    fun zoomBy(factor: Float) = animateZoom(zoom * factor, width / 2f, height / 2f)

    private fun zoomAt(target: Float, fx: Float, fy: Float) {
        val old = zoom
        val next = target.coerceIn(1f, maxZoom)
        panX = fx - width / 2f - (fx - panX - width / 2f) / old * next
        panY = fy - height / 2f - (fy - panY - height / 2f) / old * next
        zoom = next
        if (next == 1f) {
            panX = 0f
            panY = 0f
        }
        onMotion(zoom, false)
        changed()
    }

    private fun animateZoom(target: Float, fx: Float, fy: Float) {
        if (!settled()) return
        ValueAnimator.ofFloat(zoom, target.coerceIn(1f, maxZoom)).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { zoomAt(it.animatedValue as Float, fx, fy) }
            start()
        }
    }

    private fun changed() {
        clampPan()
        removeCallbacks(settle)
        postDelayed(settle, 90)
        invalidate()
    }

    private fun margin() = 56 * density

    private fun rect(i: Int): RectF {
        val availW = width - 24 * density
        val availH = height - margin() * 2
        val ratio = ratios[i]
        val w = min(availW, availH / ratio)
        val h = w * ratio
        val left = (width - w) / 2
        val top = (height - h) / 2
        return RectF(left, top, left + w, top + h)
    }

    private fun clampPan() {
        if (ratios.isEmpty()) return
        val r = rect(page)
        val limitX = max(0f, (r.width() * zoom - width) / 2 + 24 * density)
        val limitY = max(0f, (r.height() * zoom - height) / 2 + margin())
        panX = panX.coerceIn(-limitX, limitX)
        panY = panY.coerceIn(-limitY, limitY)
    }

    private fun load(i: Int) {
        if (ratios.isEmpty() || i !in 0 until count) return
        if (rendered[i] == rect(i).width().toInt() || !loading.add(i)) return
        val r = rect(i)
        val w = r.width().toInt().coerceAtLeast(1)
        val h = r.height().toInt().coerceAtLeast(1)
        worker.execute {
            val bitmap = if (abs(i - page) <= 2) runCatching { draw(i, (w * quality).toInt(), (h * quality).toInt()) }.getOrNull() else null
            post {
                loading.remove(i)
                if (bitmap != null && rect(i).width().toInt() == w) {
                    bitmaps[i] = bitmap
                    rendered[i] = w
                }
                if (!peeked && bitmaps.containsKey(page) && bitmaps.containsKey(page + 1)) postDelayed({ peek() }, 500)
                invalidate()
            }
        }
    }

    private fun draw(i: Int, w: Int, h: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        pdf.openPage(i).use {
            val matrix = Matrix().apply { setScale(w.toFloat() / it.width, h.toFloat() / it.height) }
            it.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
        return bitmap
    }

    private fun renderSharp() {
        if (ratios.isEmpty() || zoom < 1.05f || !settled()) return
        val i = page
        val z = zoom
        val r = rect(i)
        val scale = min(z * 1.25f, 4096f / max(r.width(), r.height()))
        val w = (r.width() * scale).toInt()
        val h = (r.height() * scale).toInt()
        worker.execute {
            val bitmap = runCatching { draw(i, w, h) }.getOrNull()
            post {
                if (bitmap != null && i == page) sharp = Triple(i, z, bitmap)
                invalidate()
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        sharp = null
        invalidate()
    }

    private fun flat(canvas: Canvas, i: Int, dx: Float) {
        if (i !in 0 until count) return
        val r = rect(i)
        r.offset(dx, 0f)
        paint.colorFilter = pagePaint.colorFilter
        if (dx == 0f && curl && i > 0) {
            val unit = 1.5f * density
            for (k in min(5, (count - 1 - i + 5) / 6) downTo 1) {
                paint.color = if (k % 2 == 0) 0xFFD6D6D6.toInt() else 0xFFF0F0F0.toInt()
                canvas.drawRect(r.left + k * unit, r.top + k * unit / 2, r.right + k * unit, r.bottom + k * unit / 2, paint)
            }
        }
        paint.colorFilter = null
        for (k in 3 downTo 1) {
            paint.color = Color.argb(16, 0, 0, 0)
            canvas.drawRect(r.left - k * 2 * density, r.top - k * density, r.right + k * 2 * density, r.bottom + k * 3 * density, paint)
        }
        paint.color = Color.WHITE
        canvas.drawRect(r, paint)
        val s = sharp
        val source = if (s != null && s.first == i && dx == 0f && zoom > 1.05f) s.third else bitmaps[i]
        if (source != null) canvas.drawBitmap(source, null, r, pagePaint)
    }

    override fun onDraw(canvas: Canvas) {
        if (ratios.isEmpty()) return
        for (i in page - 1..page + 2) load(i)
        bitmaps.keys.retainAll { abs(it - page) <= 3 }
        rendered.keys.retainAll(bitmaps.keys)
        val k = floor(pos).toInt().coerceIn(0, count - 1)
        t = pos - k
        if (abs(pos - pos.roundToInt()) < 0.002f || k + 1 >= count) {
            canvas.save()
            canvas.translate(panX, panY)
            canvas.scale(zoom, zoom, width / 2f, height / 2f)
            flat(canvas, pos.roundToInt(), 0f)
            canvas.restore()
        } else if (curl) {
            drawCurl(canvas, bitmaps[k] ?: blank, rect(k), k + 1)
        } else {
            flat(canvas, k + 1, (1 - t) * (width + gap))
            flat(canvas, k, -t * (width + gap))
        }
    }

    private fun clip(points: FloatArray, nx: Float, ny: Float, mx: Float, my: Float, keep: Float): Path {
        val out = ArrayList<Float>()
        val n = points.size / 2
        for (i in 0 until n) {
            val ax = points[i * 2]
            val ay = points[i * 2 + 1]
            val bx = points[(i + 1) % n * 2]
            val by = points[(i + 1) % n * 2 + 1]
            val sa = ((ax - mx) * nx + (ay - my) * ny) * keep
            val sb = ((bx - mx) * nx + (by - my) * ny) * keep
            if (sa >= 0) {
                out.add(ax)
                out.add(ay)
            }
            if (sa * sb < 0) {
                val u = sa / (sa - sb)
                out.add(ax + (bx - ax) * u)
                out.add(ay + (by - ay) * u)
            }
        }
        return Path().apply {
            for (i in 0 until out.size / 2) if (i == 0) moveTo(out[0], out[1]) else lineTo(out[i * 2], out[i * 2 + 1])
            close()
        }
    }

    private fun shade(canvas: Canvas, mx: Float, my: Float, nx: Float, ny: Float, length: Float, peak: Int) {
        paint.color = Color.BLACK
        val mid = ((peak ushr 24) / 3) shl 24
        paint.shader = LinearGradient(mx, my, mx + nx * length, my + ny * length, intArrayOf(peak, mid, 0), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
    }

    private fun drawCurl(canvas: Canvas, front: Bitmap, box: RectF, under: Int) {
        val cx = box.right
        val cy = if (cornerTop) box.top else box.bottom
        val px = cx - 2 * box.width() * t
        val py = cy + yOffset * sin(PI * t).toFloat()
        val d = hypot(px - cx, py - cy)
        flat(canvas, under, 0f)
        if (d < 1f) {
            canvas.drawBitmap(front, null, box, pagePaint)
            return
        }
        val nx = (px - cx) / d
        val ny = (py - cy) / d
        val mx = (cx + px) / 2
        val my = (cy + py) / 2
        val corners = floatArrayOf(box.left, box.top, box.right, box.top, box.right, box.bottom, box.left, box.bottom)
        val keep = clip(corners, nx, ny, mx, my, 1f)
        val flap = clip(corners, nx, ny, mx, my, -1f)
        val shadow = min(90 * density, d)
        canvas.save()
        canvas.clipPath(flap)
        shade(canvas, mx, my, -nx, -ny, 60 * density, 0x66000000)
        canvas.restore()
        canvas.save()
        canvas.clipPath(keep)
        canvas.drawBitmap(front, null, box, pagePaint)
        shade(canvas, mx, my, nx, ny, shadow, 0x77000000)
        canvas.restore()
        val dot = mx * nx + my * ny
        val reflect = Matrix().apply {
            setValues(floatArrayOf(1 - 2 * nx * nx, -2 * nx * ny, 2 * dot * nx, -2 * nx * ny, 1 - 2 * ny * ny, 2 * dot * ny, 0f, 0f, 1f))
        }
        canvas.save()
        canvas.clipRect(box.left, 0f, width.toFloat(), height.toFloat())
        canvas.concat(reflect)
        canvas.clipPath(flap)
        canvas.drawBitmap(front, null, box, pagePaint)
        paint.color = 0xE8F4F0E6.toInt()
        canvas.drawPath(flap, paint)
        shade(canvas, mx, my, -nx, -ny, max(d, 40 * density), 0x66000000)
        paint.color = Color.BLACK
        paint.shader = LinearGradient(mx, my, mx - nx * 14 * density, my - ny * 14 * density, 0x55FFFFFF, 0, Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
        canvas.restore()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            motion?.cancel()
            motion = null
            dragging = false
            setPos(pos.roundToInt().toFloat())
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomAt(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            animateZoom(if (zoom > 1.05f) 1f else doubleTapZoom, e.x, e.y)
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val direction = if (e.x > width * 0.75f) 1 else if (e.x < width * 0.25f) -1 else 0
            if (curl && zoom == 1f && direction != 0 && settled()) flip(direction) else onTap()
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (ratios.isEmpty()) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) tracker.clear()
        tracker.addMovement(event)
        pinch.onTouchEvent(event)
        taps.onTouchEvent(event)
        if (pinch.isInProgress || event.pointerCount > 1) {
            dragging = false
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                motion?.cancel()
                motion = null
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                startPos = pos
                PagerMath.limits(pos, last().toInt()).let {
                    limitLo = it.first
                    limitHi = it.second
                }
                edgeSwipe = 0f
                dragging = abs(pos - pos.roundToInt()) > 0.002f
                cornerTop = event.y < height / 2f
                yOffset = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                if (zoom > 1.02f) {
                    val want = panX + event.x - lastX
                    panX = want
                    panY += event.y - lastY
                    clampPan()
                    val lost = want - panX
                    if (lost != 0f) edgeSwipe += lost else edgeSwipe = 0f
                    if (abs(edgeSwipe) > 24 * density) {
                        zoom = 1f
                        panX = 0f
                        panY = 0f
                        sharp = null
                        dragging = true
                        downX = event.x
                        startPos = pos
                        PagerMath.limits(pos, last().toInt()).let {
                            limitLo = it.first
                            limitHi = it.second
                        }
                        onMotion(zoom, true)
                        PagerMath.limits(pos, last().toInt()).let {
                            limitLo = it.first
                            limitHi = it.second
                        }
                        edgeSwipe = 0f
                        onMotion(1f, true)
                    }
                    changed()
                } else {
                    val dx = event.x - downX
                    if (!dragging && abs(dx) > 16 * density && abs(dx) > abs(event.y - downY)) {
                        dragging = true
                        downX = event.x
                        startPos = pos
                    }
                    if (dragging) {
                        val gain = if (curl) 0.8f else 1f
                        setPos((startPos - (event.x - downX) * gain / width).coerceIn(limitLo, limitHi))
                        yOffset = ((event.y - downY) * 0.9f).coerceIn(-height * 0.4f, height * 0.4f)
                    }
                }
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                tracker.computeCurrentVelocity(1000)
                val speed = abs(tracker.xVelocity)
                val gain = if (curl) 0.8f else 1f
                val target = PagerMath.release(pos, startPos, -tracker.xVelocity / width * gain, event.actionMasked == MotionEvent.ACTION_CANCEL, last().toInt())
                glide(target.toFloat(), speed)
            }
        }
        return true
    }
}
