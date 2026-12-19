package io.github.debguin452.seepdf

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.*
import android.print.*
import android.provider.OpenableColumns
import android.text.InputType
import android.media.AudioManager
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import java.io.File

class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var view: PdfView
    private var uri: Uri? = null
    private var dark = false
    private lateinit var home: View
    private lateinit var viewer: View
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var recentList: LinearLayout
    private lateinit var name: TextView
    private lateinit var indicator: TextView
    private val accent = 0xFFFACC15.toInt()
    private val paper get() = if (dark) 0xFF262626.toInt() else 0xFFFFFFFF.toInt()
    private val soft get() = if (dark) 0xFF1F1F1F.toInt() else 0xFFF5F5F5.toInt()
    private val ink get() = if (dark) 0xFFF5F5F5.toInt() else 0xFF171717.toInt()
    private val muted get() = if (dark) 0xFFA3A3A3.toInt() else 0xFF737373.toInt()

    override fun onCreate(state: Bundle?) {
        prefs = Prefs(this)
        val choice = prefs[Option.THEME]
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        dark = choice == 1 || (choice == 2 && night)
        setTheme(if (dark) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        super.onCreate(state)
        PDFBoxResourceLoader.init(applicationContext)
        window.statusBarColor = paper
        view = PdfView(this, prefs)
        view.canvasColor = soft
        view.onPage = ::pageChanged
        view.onTap = ::tapped
        view.onMotion = ::motion
        if (state == null) cacheDir.listFiles()?.filter { it.name.startsWith("open") }?.forEach { it.delete() }
        build()
        bars(true)
        fillRecent()
        applyWindow()
        if (state == null) Updater.check(this, prefs, false)
        if (state == null && !prefs.store.getBoolean("tour", false)) tour()
        val saved = state?.getString("uri")?.let(Uri::parse)
        if (saved != null) open(saved, state.getInt("page")) else handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    @Suppress("DEPRECATION")
    private fun handle(intent: Intent) {
        val target = if (intent.action == Intent.ACTION_SEND) intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) else intent.data
        val page = intent.getIntExtra("page", -1).takeIf { it >= 0 }
        target?.let { open(it, page, intent.getStringExtra("password")) }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        uri?.let {
            out.putString("uri", it.toString())
            out.putInt("page", shown)
        }
    }

    override fun onPause() {
        savePage()
        super.onPause()
    }

    private fun savePage() {
        uri?.let { if (view.count > 0) prefs.store.edit().putInt("page:$it", shown).putInt("count:$it", view.count).apply() }
    }

    private fun nameOf(target: Uri) = runCatching {
        contentResolver.query(target, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: target.lastPathSegment ?: "document.pdf"

    private var local: File? = null
    private var book: BookView? = null
    private var shown = 0
    private var barsOn = true
    private var zoomHidden = false

    private fun backdrop() = intArrayOf(soft, android.graphics.Color.BLACK, android.graphics.Color.WHITE)[prefs[Option.BACKGROUND]]

    private fun tuneBook() {
        book?.apply {
            maxZoom = floatArrayOf(8f, 5f, 12f)[prefs[Option.MAX_ZOOM]].coerceAtMost(6f)
            doubleTapZoom = floatArrayOf(2.5f, 2f, 3f)[prefs[Option.DOUBLE_TAP]]
        }
    }

    private fun restyle() {
        view.restyle()
        book?.restyle(backdrop(), ui.pageFilter(prefs[Option.PAGES]))
    }

    private fun motion(zoom: Float, scrolling: Boolean) {
        if (prefs[Option.IMMERSIVE] != 0) return
        if (zoom > 1.05f) {
            if (barsOn) {
                zoomHidden = true
                bars(false, false)
            }
        } else if (zoomHidden) {
            zoomHidden = false
            bars(true, false)
        } else if (scrolling && barsOn) bars(false, false)
    }
    private val ui by lazy { Ui(this, prefs) }
    private lateinit var scrubber: Scrubber

    private fun pageChanged(page: Int, count: Int) {
        shown = page
        scrubber.count = count
        scrubber.page = page
        indicator.text = if (prefs[Option.NUMBER] == 0) "${page + 1} / $count" else ""
    }

    private fun tapped() {
        if (prefs[Option.IMMERSIVE] == 0) bars(!barsOn)
    }

    private fun goTo(page: Int) {
        if (book != null) book?.go(page) else view.go(page)
    }

    private fun step(direction: Int) {
        if (book != null) book?.flip(direction) else view.go(shown + direction)
    }

    private fun zoomBy(factor: Float) {
        if (book != null) book?.zoomBy(factor) else view.zoomBy(factor)
    }

    private fun closeBook() {
        book?.let {
            viewer.let { v -> (v as FrameLayout).removeView(it) }
            it.close()
        }
        book = null
    }

    private fun applyMode() {
        closeBook()
        val path = local?.path
        val mode = prefs[Option.MODE]
        if (mode == 0 || path == null) {
            view.visibility = View.VISIBLE
            if (view.count > 0) view.go(shown)
            return
        }
        val created = runCatching { BookView(this, path, shown, mode == 2, prefs[Option.SOUND] == 0 && getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL, backdrop(), ui.pageFilter(prefs[Option.PAGES])) }.getOrNull() ?: return
        created.onPage = ::pageChanged
        created.onTap = ::tapped
        created.onMotion = ::motion
        book = created
        tuneBook()
        (viewer as FrameLayout).addView(created, 1)
        book = created
        view.visibility = View.GONE
        pageChanged(created.page, created.count)
    }

    private fun open(target: Uri, page: Int? = null, password: String? = null) {
        savePage()
        closeBook()
        val first = page ?: if (prefs[Option.RESUME] == 0) prefs.store.getInt("page:$target", 0) else 0
        Thread {
            var locked = false
            var copy: File? = null
            val file = runCatching {
                var temp = File.createTempFile("open", ".pdf", cacheDir)
                copy = temp
                contentResolver.openInputStream(target)!!.use { input -> temp.outputStream().use { input.copyTo(it) } }
                if (password != null) {
                    val plain = File.createTempFile("open", ".pdf", cacheDir)
                    PDDocument.load(temp, password).use {
                        it.isAllSecurityToBeRemoved = true
                        it.save(plain)
                    }
                    temp.delete()
                    temp = plain
                    copy = plain
                }
                try {
                    PdfRenderer(ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)).close()
                } catch (e: SecurityException) {
                    locked = true
                    throw e
                }
                ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
            }.onFailure { locked = locked || it is InvalidPasswordException }.getOrNull()
            runOnUiThread {
                if (file == null) {
                    copy?.delete()
                    return@runOnUiThread if (locked) askPassword(target, page, password != null) else fail()
                }
                local?.delete()
                local = copy
                uri = target
                val shown = nameOf(target)
                title = shown
                name.text = shown
                prefs.store.edit().putString("name:$target", shown).apply()
                showViewer()
                prefs.recent = listOf(target.toString()) + (prefs.recent - target.toString())
                view.open(file, first) { showHome(); fail() }
                applyMode()
            }
        }.start()
    }

    private fun fail() = Toast.makeText(this, "Cannot open this PDF. It may be damaged, protected or moved.", Toast.LENGTH_LONG).show()

    private fun askPassword(target: Uri, page: Int?, wrong: Boolean) {
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        AlertDialog.Builder(this).setTitle(if (wrong) "Wrong password, try again" else "Password required").setView(input)
            .setPositiveButton("Open") { _, _ -> open(target, page, input.text.toString()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun edit(action: String) {
        val intent = Intent(this, EditorActivity::class.java).setAction(action)
        if (action == "edit") intent.putExtra("path", local?.path)
        startActivityForResult(intent, 2)
    }

    private fun pick() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE)
        startActivityForResult(intent, 1)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val target = data?.data ?: return
        runCatching { contentResolver.takePersistableUriPermission(target, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        open(target)
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun shape(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }

    private fun label(value: String, size: Float, color: Int = ink) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun icon(res: Int, name: String, action: (View) -> Unit) = ImageButton(this).apply {
        setImageResource(res)
        setColorFilter(ink)
        background = null
        contentDescription = name
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener(action)
    }

    /** Hold past [delay]ms and [action] repeats every [interval]ms until released. A quick tap still fires the normal click exactly once. */
    private fun <T : View> T.repeatable(delay: Long = 420, interval: Long = 130, action: () -> Unit): T {
        val handler = Handler(Looper.getMainLooper())
        var repeating = false
        val tick = object : Runnable {
            override fun run() {
                repeating = true
                action()
                handler.postDelayed(this, interval)
            }
        }
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    repeating = false
                    handler.postDelayed(tick, delay)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(tick)
                    if (repeating) return@setOnTouchListener true // suppress the trailing single click — the hold already stepped
                }
            }
            false
        }
        return this
    }

    private fun build() {
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_file)
            setColorFilter(0xFF171717.toInt())
            background = shape(accent, 22)
            setPadding(dp(22), dp(22), dp(22), dp(22))
        }
        val openButton = label("Open PDF", 16f, 0xFF171717.toInt()).apply {
            typeface = Typeface.DEFAULT_BOLD
            background = shape(accent, 99)
            setPadding(dp(32), dp(14), dp(32), dp(14))
            setOnClickListener { pick() }
        }
        recentList = column()
        val center = column().apply {
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            addView(logo, dp(88), dp(88))
            addView(label("SeePDF", 18f).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(20), 0, dp(20)) }, -2, -2)
            addView(openButton, -2, -2)
            val tools = Ui(this@MainActivity, prefs)
            addView(row().apply {
                addView(tools.pill("Images to PDF", R.drawable.ic_image, false) { edit("images") })
                addView(tools.pill("Scan", R.drawable.ic_camera, false) { edit("camera") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
            addView(ScrollView(context).apply { addView(recentList) }, LinearLayout.LayoutParams(-1, resources.displayMetrics.heightPixels / 3).apply { topMargin = dp(24) })
        }
        home = FrameLayout(this).apply {
            setBackgroundColor(paper)
            addView(center)
            addView(label("Privacy  ·  Terms  ·  Licences", 12f, muted).apply { setPadding(dp(16), dp(14), dp(16), dp(22)); setOnClickListener { showLegal() } }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            addView(icon(R.drawable.ic_settings, "Settings") { settings() }, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END))
        }
        name = label("", 15f).apply { typeface = Typeface.DEFAULT_BOLD; isSingleLine = true; ellipsize = TextUtils.TruncateAt.MIDDLE }
        indicator = label("", 13f, muted).apply { gravity = Gravity.CENTER; minWidth = dp(72); setOnClickListener { jump() } }
        topBar = row().apply {
            setBackgroundColor(paper)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            addView(icon(R.drawable.ic_back, "Back") { showHome() })
            addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            addView(icon(R.drawable.ic_more, "More") { more(it) })
        }
        bottomBar = row().apply {
            setBackgroundColor(paper)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
            addView(icon(R.drawable.ic_prev, "Previous page") { step(-1) }.repeatable { step(-1) })
            addView(indicator)
            addView(icon(R.drawable.ic_next, "Next page") { step(1) }.repeatable { step(1) })
            addView(icon(R.drawable.ic_zoom_out, "Zoom out") { zoomBy(0.8f) })
            addView(icon(R.drawable.ic_zoom_in, "Zoom in") { zoomBy(1.25f) })
        }
        viewer = FrameLayout(this).apply {
            addView(view)
            scrubber = Scrubber(context).apply { onSeek = { goTo(it) } }
            // Wider than the visible 56dp track so the page-count bubble
            // (drawn to the LEFT of the track) isn't clipped by the view's
            // own bounds — touches outside the track still pass through.
            addView(scrubber, FrameLayout.LayoutParams(dp(220), -1, Gravity.END).apply { topMargin = dp(64); bottomMargin = dp(64) })
            addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addView(bottomBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        setContentView(FrameLayout(this).apply { addView(viewer); addView(home) })
    }

    private fun showViewer() {
        home.animate().alpha(0f).setDuration(220).withEndAction { home.visibility = View.GONE }.start()
        bars(true)
    }

    private fun showHome() {
        savePage()
        uri = null
        bars(true)
        home.alpha = 0f
        home.visibility = View.VISIBLE
        home.animate().alpha(1f).setDuration(220).start()
        fillRecent()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (uri != null) showHome() else super.onBackPressed()
    }

    private fun fillRecent() {
        recentList.removeAllViews()
        for ((index, entry) in prefs.recent.withIndex()) {
            val item = row().apply {
                background = ui.ripple(soft, 10)
                alpha = 0f
                translationY = dp(14).toFloat()
                animate().alpha(1f).translationY(0f).setStartDelay(60L * index).setDuration(240).start()
                setPadding(dp(14), dp(12), dp(14), dp(12))
                addView(label(prefs.store.getString("name:$entry", "document.pdf")!!, 14f).apply { isSingleLine = true }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(label("p.${prefs.store.getInt("page:$entry", 0) + 1}/${prefs.store.getInt("count:$entry", 1)}", 12f, muted))
                setOnClickListener { open(Uri.parse(entry)) }
                setOnLongClickListener { prefs.recent = prefs.recent - entry; fillRecent(); true }
            }
            recentList.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun more(anchor: View) {
        val menu = PopupMenu(this, anchor)
        val actions = listOf<Pair<String, () -> Unit>>(
            "Document info" to { Toast.makeText(this, "${name.text} · ${view.count} pages", Toast.LENGTH_LONG).show() },
            "Go to page" to { jump() },
            "Search" to { search() },
            "Full screen" to { bars(false) },
            "Print" to { print() },
            "Share" to { share() },
            "Edit pages" to { edit("edit") },
            "Take the tour" to { tour() },
            "Check for updates" to { Updater.check(this, prefs, true) },
            "Settings" to { settings() },
            "About and legal" to { showLegal() }
        )
        actions.forEachIndexed { i, (title, _) -> menu.menu.add(0, i, i, title) }
        menu.setOnMenuItemClickListener { actions[it.itemId].second(); true }
        menu.show()
    }

    private fun settings() {
        val dialog = Dialog(this)
        val list = column().apply { setPadding(dp(20), dp(12), dp(20), dp(24)) }
        for (option in Option.entries) {
            val group = row().apply { background = shape(soft, 8); setPadding(dp(2), dp(2), dp(2), dp(2)) }
            fun paint() {
                for (i in 0 until group.childCount) {
                    val selected = i == prefs[option]
                    (group.getChildAt(i) as TextView).apply {
                        background = if (selected) shape(accent, 6) else null
                        setTextColor(if (selected) 0xFF171717.toInt() else ink)
                    }
                }
            }
            option.labels.forEachIndexed { i, value ->
                group.addView(label(value, 12f).apply {
                    setPadding(dp(9), dp(7), dp(9), dp(7))
                    setOnClickListener {
                        prefs[option] = i
                        paint()
                        if (option == Option.THEME) {
                            dialog.dismiss()
                            recreate()
                            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                        } else {
                            when (option) {
                                Option.MODE, Option.SOUND -> applyMode()
                                Option.PAGES, Option.BACKGROUND -> restyle()
                                Option.FIT, Option.GAP, Option.QUALITY, Option.MAX_ZOOM, Option.DOUBLE_TAP -> {
                                    view.refresh()
                                    tuneBook()
                                }
                                Option.NUMBER -> pageChanged(shown, scrubber.count)
                                else -> {}
                            }
                            applyWindow()
                        }
                    }
                })
            }
            paint()
            list.addView(row().apply {
                setPadding(0, dp(10), 0, dp(10))
                addView(label(option.title, 14f), LinearLayout.LayoutParams(0, -2, 1f))
                addView(group)
            }, -1, -2)
        }
        list.addView(ui.label("Check for updates now", 14f, ui.muted).apply {
            setPadding(0, ui.dp(16), 0, 0)
            setOnClickListener { Updater.check(this@MainActivity, prefs, true) }
        })
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(ScrollView(this).apply { addView(list) })
        dialog.window?.apply {
            setBackgroundDrawable(shape(paper, 18))
            setGravity(Gravity.BOTTOM)
            setLayout(-1, resources.displayMetrics.heightPixels * 7 / 10)
        }
        dialog.show()
        dialog.window?.decorView?.apply {
            translationY = dp(600).toFloat()
            animate().translationY(0f).setDuration(280).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    private fun tour(step: Int = 0) {
        val pages = listOf(
            "Welcome to SeePDF" to "Open a PDF, scan documents with the camera, or turn photos into a PDF. Everything stays on your phone.",
            "Read your way" to "Swipe to turn pages, pinch to zoom and double tap to zoom in. Tap the page to show or hide the toolbars. Drag the handle on the right edge to jump through the document.",
            "Three ways to turn pages" to "Settings has Scroll, Slide and Book. Book mode curls the page like paper and plays a quiet page sound.",
            "Make it yours" to "Theme, page colours, spacing, zoom, sound and update checks are all in Settings. You can replay this tour from the menu."
        )
        val last = step == pages.lastIndex
        val done = { prefs.store.edit().putBoolean("tour", true).apply() }
        AlertDialog.Builder(this).setTitle(pages[step].first).setMessage(pages[step].second)
            .setPositiveButton(if (last) "Done" else "Next") { _, _ -> if (last) done() else tour(step + 1) }
            .setNegativeButton("Skip") { _, _ -> done() }
            .setCancelable(false)
            .show()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            view.trim()
            book?.trim()
        }
    }

    private fun search() {
        val file = local ?: return
        val input = EditText(this).apply { hint = "Search text" }
        AlertDialog.Builder(this).setTitle("Search").setView(input)
            .setPositiveButton("Find") { _, _ -> find(file, input.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun find(file: File, query: String) {
        if (query.isEmpty()) return
        val wait = AlertDialog.Builder(this).setMessage("Searching…").setCancelable(false).show()
        Thread {
            val hits = runCatching {
                val found = mutableListOf<Int>()
                PDDocument.load(file).use { doc ->
                    val stripper = PDFTextStripper()
                    for (p in 1..doc.numberOfPages) {
                        stripper.startPage = p
                        stripper.endPage = p
                        if (stripper.getText(doc).contains(query, ignoreCase = true)) found.add(p - 1)
                    }
                }
                found
            }.getOrNull()
            runOnUiThread {
                wait.dismiss()
                when {
                    hits == null -> Toast.makeText(this, "Search is not available for this file", Toast.LENGTH_LONG).show()
                    hits.isEmpty() -> Toast.makeText(this, "No matches", Toast.LENGTH_SHORT).show()
                    else -> AlertDialog.Builder(this).setTitle("${hits.size} pages")
                        .setItems(hits.map { "Page ${it + 1}" }.toTypedArray()) { _, i -> goTo(hits[i]) }
                        .show()
                }
            }
        }.start()
    }

    private fun jump() {
        if (view.count == 0) return
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        AlertDialog.Builder(this).setTitle("Page 1–${view.count}").setView(input)
            .setPositiveButton("Go") { _, _ -> input.text.toString().toIntOrNull()?.let { goTo(it - 1) } }
            .show()
    }

    private fun share() {
        val target = uri ?: return
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, target).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri("", target)
        startActivity(Intent.createChooser(send, null))
    }

    private fun print() {
        val target = uri ?: return
        val name = title.toString()
        getSystemService(PrintManager::class.java).print(name, object : PrintDocumentAdapter() {
            override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
                callback.onLayoutFinished(PrintDocumentInfo.Builder(name).build(), old != new)
            }

            override fun onWrite(pages: Array<out PageRange>, destination: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
                runCatching {
                    contentResolver.openInputStream(target)!!.use { input ->
                        ParcelFileDescriptor.AutoCloseOutputStream(destination.dup()).use { input.copyTo(it) }
                    }
                }.onSuccess { callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) }
                    .onFailure { callback.onWriteFailed(it.message) }
            }
        }, null)
    }

    private fun applyWindow() {
        requestedOrientation = intArrayOf(
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        )[prefs[Option.ORIENTATION]]
        view.keepScreenOn = prefs[Option.AWAKE] == 1
    }

    @Suppress("DEPRECATION")
    private fun bars(visible: Boolean, system: Boolean = true) {
        barsOn = visible
        val fast = DecelerateInterpolator()
        topBar.animate().translationY(if (visible) 0f else -topBar.height.toFloat()).alpha(if (visible) 1f else 0f).setDuration(200).setInterpolator(fast).start()
        bottomBar.animate().translationY(if (visible) 0f else bottomBar.height.toFloat()).alpha(if (visible) 1f else 0f).setDuration(200).setInterpolator(fast).start()
    }

    override fun onDestroy() {
        closeBook()
        super.onDestroy()
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val direction = when (code) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> 1
            KeyEvent.KEYCODE_VOLUME_UP -> -1
            else -> 0
        }
        if (direction == 0 || prefs[Option.VOLUME] == 0) return super.onKeyDown(code, event)
        if (book != null) book?.flip(direction) else view.scrollScreen(direction)
        return true
    }
}
