package io.github.debguin452.seepdf

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    private const val INTERVAL = 12 * 60 * 60 * 1000L
    private const val MIN_MANUAL_GAP = 8_000L // even an explicit "check now" tap shouldn't be able to spam the endpoint

    fun check(activity: Activity, prefs: Prefs, manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!manual && (prefs[Option.UPDATES] != 0 || now - prefs.store.getLong("update:checked", 0) < INTERVAL)) return
        // Stamped on ATTEMPT, not on success, so a burst of taps is capped
        // even while the first request is still in flight.
        if (manual && now - prefs.store.getLong("update:attempted", 0) < MIN_MANUAL_GAP) return
        prefs.store.edit().putLong("update:attempted", now).apply()
        Thread {
            val info = runCatching {
                val connection = URL(BuildConfig.UPDATE_URL).openConnection() as HttpURLConnection
                connection.connectTimeout = 5000
                connection.readTimeout = 5000
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("User-Agent", "SeePDF")
                connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
            }.getOrNull()
            activity.runOnUiThread { show(activity, prefs, info, manual, now) }
        }.start()
    }

    private fun show(activity: Activity, prefs: Prefs, info: JSONObject?, manual: Boolean, now: Long) {
        if (activity.isFinishing) return
        if (info == null) {
            if (manual) Toast.makeText(activity, "Could not check for updates", Toast.LENGTH_SHORT).show()
            return
        }
        prefs.store.edit().putLong("update:checked", now).apply()
        val latest = info.optString("version", info.optString("tag_name"))
        val current = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: ""
        if (!Versions.isNewer(latest, current)) {
            if (manual) Toast.makeText(activity, "You are up to date ($current)", Toast.LENGTH_SHORT).show()
            return
        }
        if (!manual && prefs.store.getString("update:skip", "") == latest) return
        var link = info.optString("apk")
        if (link.isEmpty()) {
            val assets = info.optJSONArray("assets")
            for (i in 0 until (assets?.length() ?: 0)) {
                val url = assets!!.getJSONObject(i).optString("browser_download_url")
                if (url.endsWith(".apk")) link = url
            }
        }
        if (link.isEmpty()) link = info.optString("url", info.optString("html_url"))
        AlertDialog.Builder(activity).setTitle("SeePDF $latest is available")
            .setMessage(info.optString("notes", info.optString("body")).take(400).ifEmpty { "A newer version is ready to download." })
            .setPositiveButton("Download") { _, _ -> runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } }
            .setNegativeButton("Later", null)
            .setNeutralButton("Skip this version") { _, _ -> prefs.store.edit().putString("update:skip", latest).apply() }
            .show()
    }
}
