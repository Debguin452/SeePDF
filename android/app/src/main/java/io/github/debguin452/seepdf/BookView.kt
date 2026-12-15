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
    private val backdrop: Int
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
    private val columns = 48
    private val rows = 24
    private val mesh = FloatArray((columns + 1) * (rows + 1) * 2)
    private val rustle = if (sound) createSound() else null
    private var turn = 0
    private var t = 0f
    private var downX = 0f
    private var downTime = 0L
    private var touchY = 0.5f
    private var animating = false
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

    fun zoomBy(factor: Float) {
        zoom = (zoom * factor).coerceIn(1f, 4f)
        if (zoom == 1f) {
            panX = 0f
            panY = 0f
        }
        changed()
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

    private fun flat(canvas: Canvas, i: Int, dx: Float) {
        val bitmap = bitmaps[i] ?: return
        val r = rect(i)
        r.offset(dx, 0f)
        paint.color = Color.WHITE
        paint.setShadowLayer(14 * density, 0f, 4 * density, 0x66000000)
        canvas.drawRect(r, paint)
        paint.clearShadowLayer()
        val s = sharp
        canvas.drawBitmap(if (s != null && s.first == i && s.second == zoom) s.third else bitmap, null, r, paint)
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

    private fun drawCurl(canvas: Canvas, front: Bitmap, box: RectF, under: Int) {
        val w = box.width()
        val h = box.height()
        val r = w * 0.11f
        val half = (PI * r).toFloat()
        val base = w - t * (w + r)
        val slant = sin(PI * t).toFloat() * (touchY - 0.5f) * w * 0.35f
        fun fold(row: Int) = base - slant * (row.toFloat() / rows - 0.5f)
        fun bend(x: Float, f: Float): Float {
            val d = x - f
            return when {
                d <= 0 -> x
                d < half -> f + r * sin(d / r)
                else -> f - (d - half)
            }
        }
        val below = rect(under)
        canvas.save()
        canvas.clipRect(below)
        flat(canvas, under, 0f)
        canvas.restore()
        canvas.save()
        canvas.clipRect(below)
        canvas.translate(box.left, box.top)
        shade(canvas, base, base + r * 3, 0x66000000, h)
        canvas.restore()
        canvas.translate(box.left, box.top)
        var k = 0
        for (row in 0..rows) for (column in 0..columns) {
            mesh[k++] = bend(w * column / columns, fold(row))
            mesh[k++] = h * row / rows
        }
        canvas.drawBitmapMesh(front, columns, rows, mesh, 0, null, 0, paint)
        val back = Path()
        val left = FloatArray(rows + 1)
        for (row in 0..rows) {
            val f = fold(row)
            val y = h * row / rows
            val reach = max(0f, w - f)
            val edge = if (reach > half / 2) f + r else min(w, f + r * sin(reach / r))
            left[row] = if (reach > half / 2) bend(w, f) else edge
            if (row == 0) back.moveTo(edge, y) else back.lineTo(edge, y)
        }
        for (row in rows downTo 0) back.lineTo(left[row], h * row / rows)
        back.close()
        paint.color = 0xE6F4F0E6.toInt()
        canvas.drawPath(back, paint)
        canvas.save()
        canvas.clipPath(back)
        shade(canvas, base + r, base - r, 0x55000000, h)
        canvas.restore()
        canvas.translate(-box.left, -box.top)
    }

    private fun shade(canvas: Canvas, from: Float, to: Float, start: Int, h: Float) {
        paint.color = Color.BLACK
        paint.shader = LinearGradient(from, 0f, to, 0f, start, 0, Shader.TileMode.CLAMP)
        canvas.drawRect(min(from, to), 0f, max(from, to), h, paint)
        paint.shader = null
    }

    private fun can(direction: Int) = page + direction in 0 until count && bitmaps.containsKey(page + direction)

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoom = (zoom * detector.scaleFactor).coerceIn(1f, 4f)
            changed()
            return true
        }
    })

    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            zoom = if (zoom > 1.05f) 1f else 2.5f
            panX = 0f
            panY = 0f
            changed()
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val direction = if (e.x > width * 0.75f) 1 else if (e.x < width * 0.25f) -1 else 0
            if (zoom == 1f && direction != 0 && can(direction)) {
                turn = direction
                t = if (direction > 0) 0f else 1f
                settle(true)
            } else if (direction == 0) onTap()
            return true
        }
    })

    private var lastX = 0f
    private var lastY = 0f

    override fun onTouchEvent(event: MotionEvent): Boolean {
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
                touchY = event.y / height
                turn = 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (zoom > 1.02f) {
                    panX += event.x - lastX
                    panY += event.y - lastY
                    changed()
                } else {
                    if (turn == 0 && abs(dx) > 16 * density && can(if (dx < 0) 1 else -1)) turn = if (dx < 0) 1 else -1
                    if (turn != 0) t = (if (turn > 0) -dx / width else 1 - dx / width).coerceIn(0f, 1f)
                    invalidate()
                }
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_UP -> if (turn != 0) {
                val progress = if (turn > 0) t else 1 - t
                settle(progress > 0.3f || (event.eventTime - downTime < 250 && abs(dx) > 48 * density))
            }
            MotionEvent.ACTION_CANCEL -> if (turn != 0) settle(false)
        }
        return true
    }

    private fun settle(complete: Boolean) {
        val target = if ((turn > 0) == complete) 1f else 0f
        animating = true
        if (complete) rustle?.run {
            stop()
            reloadStaticData()
            play()
        }
        ValueAnimator.ofFloat(t, target).apply {
            duration = (150 + 350 * abs(target - t)).toLong()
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
