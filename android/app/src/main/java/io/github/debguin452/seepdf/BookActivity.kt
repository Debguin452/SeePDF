package io.github.debguin452.seepdf

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.MotionEvent
import android.view.View
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.*
import kotlin.random.Random

class BookActivity : Activity() {
    private lateinit var view: BookView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val prefs = Prefs(this)
        val file = File(intent.getStringExtra("path")!!)
        val renderer = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
        view = BookView(this, renderer, state?.getInt("page") ?: intent.getIntExtra("page", 0), prefs[Option.MODE] != 1, prefs[Option.SOUND] == 0) {
            setResult(RESULT_OK, Intent().putExtra("page", it))
        }
        view.keepScreenOn = prefs[Option.AWAKE] == 1
        setContentView(view)
        setResult(RESULT_OK, Intent().putExtra("page", view.page))
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("page", view.page)
    }

    override fun onDestroy() {
        view.close()
        super.onDestroy()
    }
}

private class BookView(
    context: Context,
    private val pdf: PdfRenderer,
    var page: Int,
    private val curl: Boolean,
    private val sound: Boolean,
    private val onPage: (Int) -> Unit
) : View(context) {
    private val count = pdf.pageCount
    private val worker = Executors.newSingleThreadExecutor()
    private val bitmaps = mutableMapOf<Int, Bitmap>()
    private val loading = mutableSetOf<Int>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val columns = 48
    private val rows = 24
    private val mesh = FloatArray((columns + 1) * (rows + 1) * 2)
    private val rustle = if (sound) createSound() else null
    private var turn = 0
    private var t = 0f
    private var downX = 0f
    private var touchY = 0.5f
    private var downTime = 0L
    private var animating = false

    fun close() {
        rustle?.release()
        worker.execute { pdf.close() }
        worker.shutdown()
    }

    private fun load(i: Int) {
        if (i !in 0 until count || width == 0 || i in bitmaps || !loading.add(i)) return
        val w = width
        val h = height
        worker.execute {
            val bitmap = runCatching {
                val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                result.eraseColor(Color.WHITE)
                pdf.openPage(i).use {
                    val scale = min(w.toFloat() / it.width, h.toFloat() / it.height)
                    val matrix = Matrix().apply {
                        setScale(scale, scale)
                        postTranslate((w - it.width * scale) / 2, (h - it.height * scale) / 2)
                    }
                    it.render(result, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
                result
            }.getOrNull()
            post {
                loading.remove(i)
                if (bitmap != null && w == width && h == height) bitmaps[i] = bitmap
                invalidate()
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bitmaps.clear()
    }

    override fun onDraw(canvas: Canvas) {
        bitmaps.keys.retainAll { abs(it - page) <= 2 }
        for (i in intArrayOf(page, page + 1, page - 1)) load(i)
        canvas.drawColor(Color.WHITE)
        if (turn == 0) {
            bitmaps[page]?.let { canvas.drawBitmap(it, 0f, 0f, paint) }
            return
        }
        val front = bitmaps[if (turn > 0) page else page - 1] ?: return
        val under = bitmaps[if (turn > 0) page + 1 else page] ?: return
        if (curl) drawCurl(canvas, front, under) else {
            canvas.drawBitmap(front, -t * width, 0f, paint)
            canvas.drawBitmap(under, (1 - t) * width, 0f, paint)
        }
    }

    private fun drawCurl(canvas: Canvas, front: Bitmap, under: Bitmap) {
        val w = width.toFloat()
        val h = height.toFloat()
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
        canvas.drawBitmap(under, 0f, 0f, paint)
        shade(canvas, base, base + r * 3, 0x66000000, 0)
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
        paint.color = Color.BLACK
        canvas.save()
        canvas.clipPath(back)
        shade(canvas, base + r, base - r, 0x55000000, 0)
        canvas.restore()
    }

    private fun shade(canvas: Canvas, from: Float, to: Float, start: Int, end: Int) {
        paint.color = Color.BLACK
        paint.shader = LinearGradient(from, 0f, to, 0f, start, end, Shader.TileMode.CLAMP)
        canvas.drawRect(min(from, to), 0f, max(from, to), height.toFloat(), paint)
        paint.shader = null
    }

    private fun can(direction: Int) = page + direction in 0 until count && bitmaps.containsKey(page + direction)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (animating) return true
        val dx = event.x - downX
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downTime = event.eventTime
                touchY = event.y / height
                turn = 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (turn == 0 && abs(dx) > 16 && can(if (dx < 0) 1 else -1)) turn = if (dx < 0) 1 else -1
                if (turn != 0) t = (if (turn > 0) -dx / width else 1 - dx / width).coerceIn(0f, 1f)
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                if (turn != 0) {
                    val progress = if (turn > 0) t else 1 - t
                    val quick = event.eventTime - downTime < 250 && abs(dx) > 48
                    settle(progress > 0.3f || quick)
                } else if (abs(dx) < 16) {
                    val direction = if (event.x > width * 0.65f) 1 else if (event.x < width * 0.35f) -1 else 0
                    if (direction != 0 && can(direction)) {
                        turn = direction
                        t = if (direction > 0) 0f else 1f
                        settle(true)
                    }
                }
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
                        onPage(page)
                    }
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
