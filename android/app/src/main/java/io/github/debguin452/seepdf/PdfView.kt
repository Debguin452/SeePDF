package io.github.debguin452.seepdf

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.view.*
import android.widget.OverScroller
import java.util.concurrent.Executors
import kotlin.math.*

class PdfView(context: Context, private val prefs: Prefs) : View(context) {
    var onPage: (Int, Int) -> Unit = { _, _ -> }
    var onMotion: (Float, Boolean) -> Unit = { _, _ -> }
    var onProgress: (Float) -> Unit = {}
    private var reported = -1
    private val thumbs = object : LruCache<Int, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }
    var onTap: () -> Unit = {}
    var canvasColor = Color.LTGRAY
    private var points = 595
    var page = 0
        private set
    val count get() = ratios.size

    private class Detail(val page: Int, val area: RectF, val bitmap: Bitmap)

    private val worker = Executors.newSingleThreadExecutor()
    private var renderer: PdfRenderer? = null
    @Volatile private var generation = 0
    private var ratios = FloatArray(0)
    private var tops = FloatArray(0)
    private var total = 0f
    private var zoom = 1f
    private var ox = 0f
    private var oy = 0f
    private var startPage = 0
    private var details = listOf<Detail>()
    private val pending = mutableSetOf<Int>()
    private val cache = object : LruCache<Int, Bitmap>((Runtime.getRuntime().maxMemory() / 4).toInt()) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 18 * resources.displayMetrics.density
        color = Color.DKGRAY
    }
    private val scroller = OverScroller(context)
    private var animator: ValueAnimator? = null
    private val settle = Runnable { renderDetails() }
    private val density = resources.displayMetrics.density

    private val gap get() = intArrayOf(8, 0, 24)[prefs[Option.GAP]] * density
    private val maxZoom get() = floatArrayOf(8f, 5f, 12f)[prefs[Option.MAX_ZOOM]]
    private val inset get() = 60 * density
    private val fitZoom: Float
        get() = when {
            count == 0 || width == 0 -> 1f
            prefs[Option.FIT] == 1 -> min(1f, (height - inset * 2) / (width * ratios[0]))
            prefs[Option.FIT] == 2 -> points * density * 4 / 3 / width
            else -> 1f
        }
    private val originX get() = if (zoom < 1f) width * (1 - zoom) / 2 else -ox

    fun open(file: ParcelFileDescriptor, first: Int, onError: () -> Unit) {
        val current = ++generation
        worker.execute {
            try {
                renderer?.close()
                renderer = null
                val pdf = PdfRenderer(file)
                renderer = pdf
                val sizes = FloatArray(pdf.pageCount) { i -> pdf.openPage(i).use { it.height.toFloat() / it.width } }
                val first0 = pdf.openPage(0).use { it.width }
                post {
                    if (current != generation) return@post
                    points = first0
                    ratios = sizes
                    startPage = first.coerceIn(0, max(0, sizes.size - 1))
                    reset()
                }
            } catch (e: Exception) {
                post { onError() }
            }
        }
    }

    fun trim() {
        cache.evictAll()
        thumbs.evictAll()
        invalidate()
    }

    fun scrubTo(fraction: Float) {
        scroller.forceFinished(true)
        oy = fraction * maxY()
        changed()
    }

    fun restyle() {
        applyColours()
        invalidate()
    }

    fun refresh() {
        startPage = page
        applyColours()
        if (count > 0) reset() else invalidate()
    }

    private fun applyColours() {
        setBackgroundColor(intArrayOf(canvasColor, Color.BLACK, Color.WHITE)[prefs[Option.BACKGROUND]])
        paint.colorFilter = when (prefs[Option.PAGES]) {
            1 -> ColorMatrixColorFilter(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))
            2 -> ColorMatrixColorFilter(ColorMatrix().apply { setScale(1f, 0.93f, 0.8f, 1f) })
            else -> null
        }
    }

    private fun reset() {
        if (width == 0) return
        var y = inset
        tops = FloatArray(count) { i -> y.also { y += width * ratios[i] + gap } }
        total = y - gap + inset
        cache.evictAll()
        thumbs.evictAll()
        reported = -1
        pending.clear()
        details = emptyList()
        zoom = fitZoom
        ox = 0f
        go(startPage)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        applyColours()
        if (count == 0) return
        if (w == oldw) return
        if (oldw > 0) startPage = page
        reset()
    }

    fun go(index: Int) {
        if (count == 0) return
        scroller.forceFinished(true)
        oy = (tops[index.coerceIn(0, count - 1)] - inset) * zoom
        changed()
    }

    fun zoomBy(factor: Float) = zoomTo(zoom * factor, width / 2f, height / 2f)

    fun scrollScreen(direction: Int) {
        scroller.startScroll(ox.toInt(), oy.toInt(), 0, (direction * height * 0.9f).toInt(), 250)
        postInvalidateOnAnimation()
    }

    private fun maxX() = max(0f, width * zoom - width)
    private fun maxY() = max(0f, total * zoom - height)

    private fun changed() {
        ox = ox.coerceIn(0f, maxX())
        oy = oy.coerceIn(0f, maxY())
        if (count > 0 && tops.size == count) {
            onProgress(if (maxY() > 0f) oy / maxY() else 0f)
            page = indexAt((oy + height / 3f) / zoom)
            if (page != reported) {
                reported = page
                onPage(page, count)
            }
        }
        removeCallbacks(settle)
        postDelayed(settle, 90)
        invalidate()
    }

    private fun indexAt(y: Float): Int {
        val found = tops.binarySearch(y)
        return (if (found >= 0) found else -found - 2).coerceIn(0, count - 1)
    }

    private fun pageRect(i: Int): RectF {
        val x = originX
        val y = tops[i] * zoom - oy
        return RectF(x, y, x + width * zoom, y + width * ratios[i] * zoom)
    }

    private fun visible() = indexAt(oy / zoom)..indexAt((oy + height) / zoom)

    override fun onDraw(canvas: Canvas) {
        if (count == 0 || tops.size != count) {
            canvas.drawText("Tap to open a PDF", width / 2f, height / 2f, hint)
            return
        }
        for (i in visible()) {
            val target = pageRect(i)
            val full = cache.get(i)
            val bitmap = full ?: thumbs.get(i)
            if (bitmap == null) {
                paint.color = Color.WHITE
                canvas.drawRect(target, paint)
            } else canvas.drawBitmap(bitmap, null, target, paint)
            if (full == null) request(i)
            for (d in details) if (d.page == i) {
                val w = target.width()
                val h = target.height()
                canvas.drawBitmap(d.bitmap, null, RectF(target.left + d.area.left * w, target.top + d.area.top * h, target.left + d.area.right * w, target.top + d.area.bottom * h), paint)
            }
        }
    }

    private fun render(i: Int, w: Int, h: Int, matrix: Matrix?): Bitmap? {
        val pdf = renderer ?: return null
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        pdf.openPage(i).use {
            matrix?.preScale(1f / it.width, 1f / it.width)
            it.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
        return bitmap
    }

    private fun nearVisible(i: Int) = count > 0 && tops.size == count && i in indexAt(oy / zoom) - 1..indexAt((oy + height) / zoom) + 1

    private fun request(i: Int) {
        if (!pending.add(i)) return
        val current = generation
        val wanted = width * floatArrayOf(1f, 1.5f)[prefs[Option.QUALITY]]
        val w = min(wanted, sqrt(8_000_000f / ratios[i])).toInt().coerceAtLeast(1)
        val h = (w * ratios[i]).toInt().coerceAtLeast(1)
        worker.execute {
            val bitmap = if (current == generation && nearVisible(i)) runCatching { render(i, w, h, null) }.getOrNull() else null
            val thumb = bitmap?.let { Bitmap.createScaledBitmap(it, max(1, it.width / 8), max(1, it.height / 8), true) }
            post {
                if (current != generation) return@post
                pending.remove(i)
                if (bitmap == null || thumb == null) return@post
                cache.put(i, bitmap)
                thumbs.put(i, thumb)
                invalidate()
            }
        }
    }

    private fun renderDetails() {
        if (count == 0 || tops.size != count) return
        if (zoom <= 1.1f) {
            details = emptyList()
            invalidate()
            return
        }
        val current = generation
        val jobs = visible().mapNotNull { i ->
            val full = pageRect(i)
            val part = RectF(full)
            if (part.intersect(0f, 0f, width.toFloat(), height.toFloat())) Triple(i, full, part) else null
        }
        worker.execute {
            if (current != generation) return@execute
            val result = jobs.mapNotNull { (i, full, part) ->
                val matrix = Matrix().apply {
                    setScale(full.width(), full.width())
                    postTranslate(full.left - part.left, full.top - part.top)
                }
                val bitmap = runCatching { render(i, ceil(part.width()).toInt(), ceil(part.height()).toInt(), matrix) }.getOrNull()
                bitmap?.let {
                    val area = RectF(part.left - full.left, part.top - full.top, part.left - full.left + it.width, part.top - full.top + it.height)
                    Matrix().apply { setScale(1 / full.width(), 1 / full.height()) }.mapRect(area)
                    Detail(i, area, it)
                }
            }
            post {
                if (current != generation) return@post
                details = result
                invalidate()
            }
        }
    }

    private fun zoomTo(value: Float, fx: Float, fy: Float) {
        val x = (fx - originX) / zoom
        val y = (fy + oy) / zoom
        zoom = value.coerceIn(min(0.5f, fitZoom), maxZoom)
        ox = x * zoom - fx
        oy = y * zoom - fy
        onMotion(zoom / fitZoom, false)
        changed()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomTo(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            scroller.forceFinished(true)
            animator?.cancel()
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            ox += distanceX
            oy += distanceY
            onMotion(zoom / fitZoom, true)
            changed()
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (pinch.isInProgress) return false
            scroller.fling(ox.toInt(), oy.toInt(), -velocityX.toInt(), -velocityY.toInt(), 0, maxX().toInt(), 0, maxY().toInt())
            postInvalidateOnAnimation()
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onTap()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (count == 0) return false
            val level = floatArrayOf(2.5f, 2f, 3f)[prefs[Option.DOUBLE_TAP]]
            val target = if (zoom > fitZoom * 1.05f) fitZoom else fitZoom * level
            animator = ValueAnimator.ofFloat(zoom, target).apply {
                duration = 220
                addUpdateListener { zoomTo(it.animatedValue as Float, e.x, e.y) }
                start()
            }
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        ox = scroller.currX.toFloat()
        oy = scroller.currY.toFloat()
        changed()
        postInvalidateOnAnimation()
    }
}
