package io.github.debguin452.seepdf

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.*
import android.print.*
import android.provider.OpenableColumns
import android.text.InputType
import android.view.*
import android.widget.EditText
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var view: PdfView
    private var uri: Uri? = null

    override fun onCreate(state: Bundle?) {
        prefs = Prefs(this)
        setTheme(
            intArrayOf(
                android.R.style.Theme_DeviceDefault_DayNight,
                android.R.style.Theme_DeviceDefault_Light_DarkActionBar,
                android.R.style.Theme_DeviceDefault
            )[prefs[Option.THEME]]
        )
        super.onCreate(state)
        view = PdfView(this, prefs)
        view.onPage = { page, count ->
            actionBar?.subtitle = if (prefs[Option.NUMBER] == 0) "${page + 1} / $count" else null
        }
        view.onTap = {
            if (uri == null) pick()
            else if (prefs[Option.IMMERSIVE] == 0) fullScreen(actionBar?.isShowing == true)
        }
        setContentView(view)
        applyWindow()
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
        target?.let { open(it) }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        uri?.let {
            out.putString("uri", it.toString())
            out.putInt("page", view.page)
        }
    }

    override fun onPause() {
        savePage()
        super.onPause()
    }

    private fun savePage() {
        uri?.let { prefs.store.edit().putInt("page:$it", view.page).apply() }
    }

    private fun nameOf(target: Uri) = runCatching {
        contentResolver.query(target, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: target.lastPathSegment ?: "document.pdf"

    private fun open(target: Uri, page: Int? = null) {
        savePage()
        val first = page ?: if (prefs[Option.RESUME] == 0) prefs.store.getInt("page:$target", 0) else 0
        Thread {
            val file = runCatching {
                val copy = File.createTempFile("open", ".pdf", cacheDir)
                contentResolver.openInputStream(target)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
                ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY).also { copy.delete() }
            }.getOrNull()
            runOnUiThread {
                if (file == null) return@runOnUiThread fail()
                uri = target
                title = nameOf(target)
                prefs.recent = listOf(target.toString()) + (prefs.recent - target.toString())
                view.open(file, first) { fail() }
            }
        }.start()
    }

    private fun fail() = Toast.makeText(this, "Cannot open this PDF. It may be damaged, protected or moved.", Toast.LENGTH_LONG).show()

    private fun pick() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE)
        startActivityForResult(intent, 1)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val target = data?.data ?: return
        runCatching { contentResolver.takePersistableUriPermission(target, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        open(target)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        listOf("Open", "Recent", "Go to page", "Share", "Print", "Settings").forEachIndexed { i, label -> menu.add(0, i, i, label) }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            0 -> pick()
            1 -> recent()
            2 -> jump()
            3 -> share()
            4 -> print()
            5 -> settings()
        }
        return true
    }

    private fun recent() {
        val list = prefs.recent
        AlertDialog.Builder(this).setTitle("Recent")
            .setItems(list.map { nameOf(Uri.parse(it)) }.toTypedArray()) { _, i -> open(Uri.parse(list[i])) }
            .setNeutralButton("Clear") { _, _ -> prefs.recent = emptyList() }
            .show()
    }

    private fun jump() {
        if (view.count == 0) return
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        AlertDialog.Builder(this).setTitle("Page 1–${view.count}").setView(input)
            .setPositiveButton("Go") { _, _ -> input.text.toString().toIntOrNull()?.let { view.go(it - 1) } }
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

    private fun settings() {
        val rows = Option.entries.map { "${it.title}: ${it.labels[prefs[it]]}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Settings")
            .setItems(rows) { _, i -> choose(Option.entries[i]) }
            .setPositiveButton("Done", null)
            .show()
    }

    private fun choose(option: Option) {
        AlertDialog.Builder(this).setTitle(option.title)
            .setSingleChoiceItems(arrayOf(*option.labels), prefs[option]) { dialog, value ->
                prefs[option] = value
                dialog.dismiss()
                if (option == Option.THEME) recreate()
                else {
                    applyWindow()
                    view.refresh()
                    invalidateOptionsMenu()
                    settings()
                }
            }
            .show()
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
    private fun fullScreen(on: Boolean) {
        if (on) actionBar?.hide() else actionBar?.show()
        window.decorView.systemUiVisibility =
            if (on) View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY else 0
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val direction = when (code) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> 1
            KeyEvent.KEYCODE_VOLUME_UP -> -1
            else -> 0
        }
        if (direction == 0 || prefs[Option.VOLUME] == 0) return super.onKeyDown(code, event)
        view.scrollScreen(direction)
        return true
    }
}
