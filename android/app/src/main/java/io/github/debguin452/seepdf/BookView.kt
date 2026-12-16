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
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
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
    private var sharp: Triple<Int, Float, Bitmap>? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val pagePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { colorFilter = filter }
    private val rustle = if (sound) createSound() else null
    private var turn = 0
    private var t = 0f
    private var downX = 0f
    private var downTime = 0L
    private var downY = 0f
    private var cornerTop = false
    private var yOffset = 0f
    private var animating = false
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
        rustle?.release()
        tracker.recycle()
        worker.execute { pdf.close() }
        worker.shutdown()
    }

    fun go(index: Int) {
        page = index.coerceIn(0, max(0, count - 1))
        zoom = 1f
        panX = 0f
        panY = 0f
        onPage(page, count)
        invalidate()
    }

    fun zoomBy(factor: Float) = animateZoom(zoom * factor, width / 2f, height / 2f)

    fun flip(direction: Int) {
        if (animating || zoom != 1f || !can(direction)) return go(page + direction)
        turn = direction
        cornerTop = false
        yOffset = -height * 0.1f
        t = if (direction > 0) 0f else 1f
        settle(true)
    }

    private fun zoomAt(target: Float, fx: Float, fy: Float) {
        val old = zoom
        val next = target.coerceIn(1f, 4f)
        panX = fx - width / 2f - (fx - panX - width / 2f) / old * next
        panY = fy - height / 2f - (fy - panY - height / 2f) / old * next
        zoom = next
        if (next == 1f) {
            panX = 0f
            panY = 0f
        }
        changed()
    }

    private fun animateZoom(target: Float, fx: Float, fy: Float) {
        ValueAnimator.ofFloat(zoom, target.coerceIn(1f, 4f)).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { zoomAt(it.animatedValue as Float, fx, fy) }
            start()
        }
    }

    private fun changed() {
        clampPan()
        removeCallbacks(settle)
        postDelayed(settle, 160)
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
        if (ratios.isEmpty() || i !in 0 until count || i in bitmaps || !loading.add(i)) return
        val r = rect(i)
        val w = r.width().toInt().coerceAtLeast(1)
        val h = r.height().toInt().coerceAtLeast(1)
        worker.execute {
            val bitmap = runCatching { draw(i, w, h) }.getOrNull()
            post {
                loading.remove(i)
                if (bitmap != null && rect(i).width().toInt() == w) bitmaps[i] = bitmap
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
        if (ratios.isEmpty() || zoom < 1.05f || turn != 0) return
        val i = page
        val z = zoom
        val r = rect(i)
        val scale = min(z, 4096f / max(r.width(), r.height()))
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
        bitmaps.clear()
        sharp = null
    }

    private fun peek() {
        if (peeked || !curl || animating || turn != 0 || zoom != 1f || page + 1 >= count || !bitmaps.containsKey(page + 1)) return
        peeked = true
        turn = 1
        cornerTop = false
        yOffset = -height * 0.05f
        animating = true
        ValueAnimator.ofFloat(0f, 0.09f, 0f).apply {
            duration = 900
            addUpdateListener {
                t = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    turn = 0
                    t = 0f
                    animating = false
                    invalidate()
                }
            })
            start()
        }
    }

    private fun flat(canvas: Canvas, i: Int, dx: Float) {
        val bitmap = bitmaps[i] ?: return
        val r = rect(i)
        r.offset(dx, 0f)
        if (dx == 0f && curl && i > 0) {
            val unit = 1.5f * density
            for (k in min(5, (count - 1 - i + 5) / 6) downTo 1) {
                paint.color = if (k % 2 == 0) 0xFFD6D6D6.toInt() else 0xFFF0F0F0.toInt()
                canvas.drawRect(r.left + k * unit, r.top + k * unit / 2, r.right + k * unit, r.bottom + k * unit / 2, paint)
            }
        }
        for (k in 3 downTo 1) {
            paint.color = Color.argb(16, 0, 0, 0)
            canvas.drawRect(r.left - k * 2 * density, r.top - k * density, r.right + k * 2 * density, r.bottom + k * 3 * density, paint)
        }
        paint.color = Color.WHITE
        canvas.drawRect(r, paint)
        val s = sharp
        canvas.drawBitmap(if (s != null && s.first == i && zoom > 1.05f) s.third else bitmap, null, r, pagePaint)
    }

    override fun onDraw(canvas: Canvas) {
        if (ratios.isEmpty()) return
        bitmaps.keys.retainAll { abs(it - page) <= 2 }
        for (i in intArrayOf(page, page + 1, page - 1)) load(i)
        if (turn == 0) {
            canvas.save()
            canvas.translate(panX, panY)
            canvas.scale(zoom, zoom, width / 2f, height / 2f)
            flat(canvas, page, 0f)
            canvas.restore()
            return
        }
        val front = if (turn > 0) page else page - 1
        val under = if (turn > 0) page + 1 else page
        val frontBitmap = bitmaps[front] ?: return
        if (bitmaps[under] == null) return
        if (curl) drawCurl(canvas, frontBitmap, rect(front), under) else {
            flat(canvas, front, -t * width)
            flat(canvas, under, (1 - t) * width)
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

    private fun can(direction: Int) = page + direction in 0 until count && bitmaps.containsKey(page + direction)

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomAt(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    })

    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            animateZoom(if (zoom > 1.05f) 1f else 2.5f, e.x, e.y)
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val direction = if (e.x > width * 0.75f) 1 else if (e.x < width * 0.25f) -1 else 0
            if (zoom == 1f && direction != 0 && can(direction)) {
                turn = direction
                cornerTop = false
                yOffset = -height * 0.1f
                t = if (direction > 0) 0f else 1f
                settle(true)
            } else if (direction == 0) onTap()
            return true
        }
    })

    private var lastX = 0f
    private var lastY = 0f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) tracker.clear()
        tracker.addMovement(event)
        pinch.onTouchEvent(event)
        taps.onTouchEvent(event)
        if (animating || pinch.isInProgress || event.pointerCount > 1) return true
        val dx = event.x - downX
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                lastX = event.x
                lastY = event.y
                downTime = event.eventTime
                downY = event.y
                cornerTop = event.y < height / 2f
                yOffset = 0f
                turn = 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (zoom > 1.02f) {
                    panX += event.x - lastX
                    panY += event.y - lastY
                    changed()
                } else {
                    if (turn == 0 && abs(dx) > 16 * density && can(if (dx < 0) 1 else -1)) turn = if (dx < 0) 1 else -1
                    if (turn != 0) {
                        val gain = if (curl) 0.8f else 1f
                        t = (if (turn > 0) -dx * gain / width else 1 - dx * gain / width).coerceIn(0f, 1f)
                        yOffset = ((event.y - downY) * 0.9f).coerceIn(-height * 0.4f, height * 0.4f)
                    }
                    invalidate()
                }
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_UP -> if (turn != 0) {
                val progress = if (turn > 0) t else 1 - t
                tracker.computeCurrentVelocity(1000)
                val flick = (if (turn > 0) -tracker.xVelocity else tracker.xVelocity)
                settle(flick > 900 * density || (progress > 0.4f && flick > -500 * density), abs(tracker.xVelocity))
            }
            MotionEvent.ACTION_CANCEL -> if (turn != 0) settle(false)
        }
        return true
    }

    private fun settle(complete: Boolean, speed: Float = 0f) {
        val target = if ((turn > 0) == complete) 1f else 0f
        animating = true
        if (complete) rustle?.run {
            stop()
            reloadStaticData()
            play()
        }
        ValueAnimator.ofFloat(t, target).apply {
            duration = (abs(target - t) * width / max(speed, 1200f) * 1000).toLong().coerceIn(200L, 560L)
            interpolator = if (complete) DecelerateInterpolator(1.3f) else OvershootInterpolator(0.9f)
            addUpdateListener {
                t = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (complete) {
                        page += turn
                        sharp = null
                        onPage(page, count)
                    }
                    if (complete) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    turn = 0
                    animating = false
                    invalidate()
                }
            })
            start()
        }
    }

    private fun createSound(): AudioTrack {
        val rate = 44100
        val random = Random(7)
        var low = 0f
        var previous = 0f
        var crackle = 0f
        val samples = ShortArray(rate * 45 / 100) { i ->
            val p = i / (rate * 0.45f)
            val noise = random.nextFloat() * 2 - 1
            low += 0.35f * (noise - low)
            val band = low - previous * 0.6f
            previous = low
            if (random.nextInt(600) == 0) crackle = 1f
            crackle *= 0.985f
            val swish = sin(PI * p).toFloat().pow(1.5f) * (0.5f + crackle)
            val land = if (p > 0.78f) exp(-(p - 0.78f) * 30) else 0f
            ((band * swish * 0.5f + low * land * 0.45f).coerceIn(-1f, 1f) * 14000).toInt().toShort()
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        track.write(samples, 0, samples.size)
        return track
    }
}
