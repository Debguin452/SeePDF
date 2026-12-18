package io.github.debguin452.seepdf

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.*
import android.widget.*
import android.util.LruCache
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

const val ACTION_CREATE = "io.github.debguin452.seepdf.action.CREATE_PDF"

private val filters = arrayOf("Original", "Grey", "B&W", "Clarity", "Bright")

private data class Item(
    val image: Uri?,
    val index: Int,
    val turn: Int = 0,
    val filter: Int = 0,
    val sign: Bitmap? = null,
    val size: Float = 0.3f,
    val crop: Boolean = false,
    val x: Float = 0f,
    val y: Float = 0f
)

class EditorActivity : Activity() {
    private val items = mutableListOf<Item>()
    private val worker = Executors.newSingleThreadExecutor()
    private var pdf: PdfRenderer? = null
    private var photo: Uri? = null

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, old: View?, parent: ViewGroup) = card(position)
    }

    private lateinit var ui: Ui
    private lateinit var count: TextView
    private val thumbs = object : LruCache<Item, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: Item, value: Bitmap) = value.byteCount
    }

    override fun onCreate(state: Bundle?) {
        ui = Ui(this, Prefs(this))
        setTheme(ui.theme)
        super.onCreate(state)
        ui.system()
        count = ui.label("", 12f, ui.muted)
        val title = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(ui.label("Edit pages", 15f, bold = true))
            addView(count)
        }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ui.paper)
            setPadding(ui.dp(8), ui.dp(6), ui.dp(12), ui.dp(6))
            addView(ui.icon(R.drawable.ic_back, "Back") { finish() })
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ui.icon(R.drawable.ic_image, "Add images") { pickImages() })
            addView(ui.icon(R.drawable.ic_camera, "Add from camera") { capture() })
            addView(ui.icon(R.drawable.ic_stamp, "Watermark") { watermark() })
            addView(ui.pill("Save", R.drawable.ic_file, true) { chooseTarget() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ui.dp(6) })
        }
        val list = ListView(this).apply {
            adapter = this@EditorActivity.adapter
            divider = null
            clipToPadding = false
            setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(24))
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.soft)
            addView(bar)
            addView(list)
        })
        val path = intent.getStringExtra("path")
        if (path != null) {
            val renderer = PdfRenderer(ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY))
            pdf = renderer
            repeat(renderer.pageCount) { items.add(Item(null, it)) }
        }
        if (intent.action == ACTION_CREATE) {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.forEach { items.add(Item(it, 0)) }
        }
        refreshCount()
        if (intent.action == "images") pickImages()
        if (intent.action == "camera") capture()
    }

    private fun refreshCount() {
        count.text = if (items.size == 1) "1 page" else "${items.size} pages"
    }

    private fun card(position: Int): View {
        val item = items[position]
        val preview = ImageView(this).apply {
            adjustViewBounds = true
            minimumHeight = ui.dp(160)
            setBackgroundColor(Color.WHITE)
            contentDescription = "Page ${position + 1}"
        }
        val cached = thumbs.get(item)
        if (cached != null) preview.setImageBitmap(cached) else worker.execute {
            val bitmap = runCatching { render(item, 600) }.getOrNull()
            bitmap?.let { thumbs.put(item, it) }
            runOnUiThread { preview.setImageBitmap(bitmap) }
        }
        val tools = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.label("${position + 1}", 13f, ui.muted, true), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(12) })
            addView(ui.icon(R.drawable.ic_up, "Move up") { swap(position, position - 1) })
            addView(ui.icon(R.drawable.ic_down, "Move down") { swap(position, position + 1) })
            addView(ui.icon(R.drawable.ic_crop, "Auto-crop") { update(position, item.copy(crop = !item.crop)) })
            addView(ui.icon(R.drawable.ic_rotate, "Rotate") { update(position, item.copy(turn = (item.turn + 90) % 360)) })
            addView(ui.icon(R.drawable.ic_sliders, "Filter") { filter(position) })
            addView(ui.icon(R.drawable.ic_pen, "Sign") { sign(position) })
            addView(ui.icon(R.drawable.ic_trash, "Delete") {
                items.removeAt(position)
                refreshCount()
                adapter.notifyDataSetChanged()
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.shape(ui.paper, 14)
            setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(2))
            addView(preview, -1, -2)
            addView(tools)
        }.let { inner ->
            FrameLayout(this).apply {
                setPadding(0, ui.dp(6), 0, ui.dp(6))
                addView(inner)
            }
        }
    }

    private fun swap(a: Int, b: Int) {
        if (b !in items.indices) return
        Collections.swap(items, a, b)
        adapter.notifyDataSetChanged()
    }

    private fun update(position: Int, item: Item) {
        items[position] = item
        adapter.notifyDataSetChanged()
    }

    private fun filter(position: Int) {
        AlertDialog.Builder(this).setTitle("Filter")
            .setSingleChoiceItems(filters, items[position].filter) { dialog, i ->
                update(position, items[position].copy(filter = i))
                dialog.dismiss()
            }
            .setNeutralButton("Apply current to all") { _, _ ->
                val current = items[position].filter
                items.indices.forEach { items[it] = items[it].copy(filter = current) }
                adapter.notifyDataSetChanged()
            }
            .show()
    }

    private fun sign(position: Int) {
        val item = items[position]
        val signature = item.sign ?: return draw(position)
        AlertDialog.Builder(this).setTitle("Signature")
            .setItems(arrayOf("Move or resize", "Draw again", "Remove")) { _, i ->
                when (i) {
                    0 -> place(position, signature)
                    1 -> draw(position)
                    else -> update(position, item.copy(sign = null))
                }
            }
            .show()
    }

    private fun draw(position: Int) {
        val pad = SignaturePad(this)
        AlertDialog.Builder(this).setTitle("Draw signature").setView(pad)
            .setPositiveButton("Next") { _, _ -> pad.export()?.let { place(position, it) } }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun place(position: Int, signature: Bitmap) {
        var current = items[position].let { if (it.sign == null) it.copy(sign = signature, x = 0.7f, y = 0.85f) else it.copy(sign = signature) }
        val preview = ImageView(this).apply { adjustViewBounds = true }
        fun refresh() {
            val snapshot = current
            worker.execute {
                val bitmap = render(snapshot, 900)
                runOnUiThread { preview.setImageBitmap(bitmap) }
            }
        }
        preview.setOnTouchListener { v, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                current = current.copy(x = (e.x / v.width).coerceIn(0f, 1f), y = (e.y / v.height).coerceIn(0f, 1f))
                refresh()
            }
            true
        }
        val size = SeekBar(this).apply {
            max = 50
            progress = ((current.size - 0.1f) * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                    current = current.copy(size = 0.1f + value / 100f)
                }

                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) = refresh()
            })
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(preview)
            addView(size)
        }
        AlertDialog.Builder(this).setTitle("Tap to place, slide to resize").setView(body)
            .setPositiveButton("Done") { _, _ -> update(position, current) }
            .setNegativeButton("Cancel", null)
            .show()
        refresh()
    }

    private var mark = ""
    private var footer = false

    private fun watermark() {
        val input = EditText(this).apply { setText(mark); hint = "Watermark text" }
        AlertDialog.Builder(this).setTitle("Watermark").setView(input)
            .setPositiveButton("Diagonal") { _, _ -> setMark(input.text.toString(), false) }
            .setNegativeButton("Footer") { _, _ -> setMark(input.text.toString(), true) }
            .setNeutralButton("Remove") { _, _ -> setMark("", false) }
            .show()
    }

    private fun setMark(text: String, atFooter: Boolean) {
        mark = text.trim()
        footer = atFooter
        thumbs.evictAll()
        adapter.notifyDataSetChanged()
    }

    private fun source(item: Item, width: Int): Bitmap {
        val uri = item.image
        if (uri != null) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = min(1f, width.toFloat() / info.size.width)
                decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
            }
        }
        return pdf!!.openPage(item.index).use {
            val bitmap = Bitmap.createBitmap(width, width * it.height / it.width, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            bitmap
        }
    }

    private fun render(item: Item, width: Int): Bitmap {
        val raw = source(item, width).let { if (item.crop) autoCrop(it) else it }
        val turned = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(item.turn.toFloat()) }, true)
        val result = Bitmap.createBitmap(turned.width, turned.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(Color.WHITE)
        val grey = ColorMatrix().apply { setSaturation(0f) }
        val matrix = when (item.filter) {
            1 -> grey
            2 -> grey.apply { postConcat(contrast(2.8f, 0f)) }
            3 -> contrast(1.35f, 0f)
            4 -> contrast(1.05f, 30f)
            else -> null
        }
        canvas.drawBitmap(turned, 0f, 0f, Paint().apply { colorFilter = matrix?.let(::ColorMatrixColorFilter) })
        item.sign?.let {
            val w = result.width * item.size
            val h = w * it.height / it.width
            val left = item.x * result.width - w / 2
            val top = item.y * result.height - h / 2
            canvas.drawBitmap(it, null, RectF(left, top, left + w, top + h), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        if (mark.isNotEmpty()) {
            val stamp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(0x55, 90, 90, 90)
                textAlign = Paint.Align.CENTER
                textSize = result.width * (if (footer) 0.035f else 0.09f)
            }
            canvas.save()
            if (footer) canvas.drawText(mark, result.width / 2f, result.height * 0.98f, stamp)
            else {
                canvas.rotate(-30f, result.width / 2f, result.height / 2f)
                canvas.drawText(mark, result.width / 2f, result.height / 2f, stamp)
            }
            canvas.restore()
        }
        return result
    }

    private fun autoCrop(bitmap: Bitmap): Bitmap {
        val scale = min(1f, 320f / max(bitmap.width, bitmap.height))
        val w = max(1, (bitmap.width * scale).toInt())
        val h = max(1, (bitmap.height * scale).toInt())
        val pixels = IntArray(w * h)
        Bitmap.createScaledBitmap(bitmap, w, h, true).getPixels(pixels, 0, w, 0, 0, w, h)
        val grey = IntArray(w * h) { (Color.red(pixels[it]) * 3 + Color.green(pixels[it]) * 6 + Color.blue(pixels[it])) / 10 }
        val histogram = IntArray(256)
        grey.forEach { histogram[it]++ }
        val total = grey.size.toLong()
        var sum = 0L
        histogram.forEachIndexed { v, c -> sum += v.toLong() * c }
        var below = 0L
        var sumBelow = 0L
        var best = 0.0
        var level = 128
        for (v in 0..255) {
            below += histogram[v]
            if (below == 0L || below == total) continue
            sumBelow += v.toLong() * histogram[v]
            val a = sumBelow.toDouble() / below
            val b = (sum - sumBelow).toDouble() / (total - below)
            val spread = below.toDouble() * (total - below) * (a - b) * (a - b)
            if (spread > best) {
                best = spread
                level = v
            }
        }
        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var bestCount = 0
        var corners = FloatArray(8)
        for (start in grey.indices) {
            if (grey[start] <= level || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            val c = FloatArray(8)
            var minSum = Int.MAX_VALUE
            var maxSum = Int.MIN_VALUE
            var minDiff = Int.MAX_VALUE
            var maxDiff = Int.MIN_VALUE
            while (head < tail) {
                val p = queue[head++]
                val x = p % w
                val y = p / w
                if (x + y < minSum) { minSum = x + y; c[0] = x.toFloat(); c[1] = y.toFloat() }
                if (x - y > maxDiff) { maxDiff = x - y; c[2] = x.toFloat(); c[3] = y.toFloat() }
                if (x + y > maxSum) { maxSum = x + y; c[4] = x.toFloat(); c[5] = y.toFloat() }
                if (x - y < minDiff) { minDiff = x - y; c[6] = x.toFloat(); c[7] = y.toFloat() }
                for (n in intArrayOf(p - 1, p + 1, p - w, p + w)) {
                    if (n < 0 || n >= w * h || (n == p - 1 && x == 0) || (n == p + 1 && x == w - 1)) continue
                    if (grey[n] > level && !seen[n]) {
                        seen[n] = true
                        queue[tail++] = n
                    }
                }
            }
            if (tail > bestCount) {
                bestCount = tail
                corners = c
            }
        }
        if (bestCount < w * h * 0.2f || bestCount > w * h * 0.97f) return bitmap
        var area = 0f
        for (k in 0 until 4) {
            val n = (k + 1) % 4
            area += corners[k * 2] * corners[n * 2 + 1] - corners[n * 2] * corners[k * 2 + 1]
        }
        if (abs(area) / 2 < w * h * 0.25f) return bitmap
        fun gap(a: Int, b: Int) = hypot(corners[a * 2] - corners[b * 2], corners[a * 2 + 1] - corners[b * 2 + 1])
        val outW = max(gap(0, 1), gap(3, 2)) / scale
        val outH = max(gap(0, 3), gap(1, 2)) / scale
        if (outW < 50f || outH < 50f) return bitmap
        val source = FloatArray(8) { corners[it] / scale }
        val target = floatArrayOf(0f, 0f, outW, 0f, outW, outH, 0f, outH)
        val matrix = Matrix().apply { setPolyToPoly(source, 0, target, 0, 4) }
        val result = Bitmap.createBitmap(outW.toInt(), outH.toInt(), Bitmap.Config.ARGB_8888)
        Canvas(result).drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return result
    }

    private fun contrast(c: Float, lift: Float): ColorMatrix {
        val t = 128f * (1 - c) + lift
        return ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f))
    }

    private fun pickImages() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(intent, 1)
    }

    private fun capture() {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "scan_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        }
        photo = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        runCatching { startActivityForResult(Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, photo), 2) }
            .onFailure { toast("No camera app found") }
    }

    private fun chooseTarget() {
        if (items.isEmpty()) return toast("Add a page first")
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/pdf")
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "document.pdf")
        startActivityForResult(intent, 3)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (request == 2) {
            val shot = photo ?: return
            if (result == RESULT_OK) items.add(Item(shot, 0, crop = true)) else contentResolver.delete(shot, null, null)
        } else if (result != RESULT_OK || data == null) {
            return
        } else if (request == 1) {
            val clip = data.clipData
            val picked = if (clip != null) List(clip.itemCount) { clip.getItemAt(it).uri } else listOfNotNull(data.data)
            picked.forEach { items.add(Item(it, 0)) }
        } else {
            data.data?.let(::save)
        }
        refreshCount()
        adapter.notifyDataSetChanged()
    }

    private fun save(target: Uri) {
        val pages = items.toList()
        toast("Saving…")
        worker.execute {
            val saved = runCatching {
                val document = PdfDocument()
                pages.forEachIndexed { i, item ->
                    val bitmap = render(item, 1654)
                    val height = 595 * bitmap.height / bitmap.width
                    val page = document.startPage(PdfDocument.PageInfo.Builder(595, height, i + 1).create())
                    page.canvas.drawBitmap(bitmap, null, Rect(0, 0, 595, height), Paint(Paint.FILTER_BITMAP_FLAG))
                    document.finishPage(page)
                }
                contentResolver.openOutputStream(target, "wt")!!.use { document.writeTo(it) }
                document.close()
            }.isSuccess
            runOnUiThread {
                if (!saved) return@runOnUiThread toast("Could not save the PDF")
                setResult(RESULT_OK, Intent().setData(target))
                finish()
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        worker.execute { pdf?.close() }
        worker.shutdown()
        super.onDestroy()
    }
}

private class SignaturePad(context: Context) : View(context) {
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7f
        strokeCap = Paint.Cap.ROUND
        color = Color.rgb(20, 30, 120)
    }

    init {
        setBackgroundColor(Color.WHITE)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        setMeasuredDimension(width, width / 2)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) path.moveTo(event.x, event.y)
        path.lineTo(event.x, event.y)
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) = canvas.drawPath(path, paint)

    fun export(): Bitmap? {
        if (path.isEmpty || width == 0) return null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawPath(path, paint)
        return bitmap
    }
}
