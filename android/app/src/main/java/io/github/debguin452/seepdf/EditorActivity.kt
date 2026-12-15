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
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.math.min

private val filters = arrayOf("Original", "Grey", "B&W", "Clarity", "Bright")

private data class Item(
    val image: Uri?,
    val index: Int,
    val turn: Int = 0,
    val filter: Int = 0,
    val sign: Bitmap? = null,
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

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val bar = LinearLayout(this).apply {
            addView(button("+ Images") { pickImages() }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("+ Camera") { capture() }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("Save PDF") { chooseTarget() }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val list = ListView(this).apply { adapter = this@EditorActivity.adapter }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar)
            addView(list)
        })
        val path = intent.getStringExtra("path")
        if (path != null) {
            val renderer = PdfRenderer(ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY))
            pdf = renderer
            repeat(renderer.pageCount) { items.add(Item(null, it)) }
        }
        if (intent.action == "images") pickImages()
        if (intent.action == "camera") capture()
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        setOnClickListener { action() }
    }

    private fun card(position: Int): View {
        val item = items[position]
        val preview = ImageView(this).apply {
            adjustViewBounds = true
            minimumHeight = 400
            contentDescription = "Page ${position + 1}"
        }
        worker.execute {
            val bitmap = runCatching { render(item, 600) }.getOrNull()
            runOnUiThread { preview.setImageBitmap(bitmap) }
        }
        val tools = LinearLayout(this).apply {
            fun tool(label: String, action: () -> Unit) = addView(button(label, action), LinearLayout.LayoutParams(0, -2, 1f))
            tool("↑") { swap(position, position - 1) }
            tool("↓") { swap(position, position + 1) }
            tool("⟳") { update(position, item.copy(turn = (item.turn + 90) % 360)) }
            tool("Filter") { filter(position) }
            tool("Sign") { sign(position) }
            tool("✕") {
                items.removeAt(position)
                adapter.notifyDataSetChanged()
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(preview, -1, -2)
            addView(tools)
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
            .setItems(filters) { _, i -> update(position, items[position].copy(filter = i)) }
            .setNeutralButton("Apply current to all") { _, _ ->
                val current = items[position].filter
                items.indices.forEach { items[it] = items[it].copy(filter = current) }
                adapter.notifyDataSetChanged()
            }
            .show()
    }

    private fun sign(position: Int) {
        val pad = SignaturePad(this)
        AlertDialog.Builder(this).setTitle("Draw signature").setView(pad)
            .setPositiveButton("Next") { _, _ -> pad.export()?.let { place(position, it) } }
            .setNeutralButton("Remove") { _, _ -> update(position, items[position].copy(sign = null)) }
            .show()
    }

    private fun place(position: Int, signature: Bitmap) {
        val preview = ImageView(this).apply { adjustViewBounds = true }
        val dialog = AlertDialog.Builder(this).setTitle("Tap where to place it").setView(preview).show()
        val item = items[position].copy(sign = null)
        worker.execute {
            val bitmap = render(item, 900)
            runOnUiThread { preview.setImageBitmap(bitmap) }
        }
        preview.setOnTouchListener { v, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                update(position, item.copy(sign = signature, x = e.x / v.width, y = e.y / v.height))
                dialog.dismiss()
            }
            true
        }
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
        val raw = source(item, width)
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
            val w = result.width * 0.3f
            val h = w * it.height / it.width
            val left = item.x * result.width - w / 2
            val top = item.y * result.height - h / 2
            canvas.drawBitmap(it, null, RectF(left, top, left + w, top + h), Paint(Paint.FILTER_BITMAP_FLAG))
        }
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
            if (result == RESULT_OK) items.add(Item(shot, 0)) else contentResolver.delete(shot, null, null)
        } else if (result != RESULT_OK || data == null) {
            return
        } else if (request == 1) {
            val clip = data.clipData
            val picked = if (clip != null) List(clip.itemCount) { clip.getItemAt(it).uri } else listOfNotNull(data.data)
            picked.forEach { items.add(Item(it, 0)) }
        } else {
            data.data?.let(::save)
        }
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
