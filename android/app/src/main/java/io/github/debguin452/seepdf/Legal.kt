package io.github.debguin452.seepdf

import android.app.Activity
import android.app.AlertDialog

private const val CONTACT = "https://github.com/Debguin452/SeePDF/issues"

private val privacy = """
Effective 15 December 2026. SeePDF is published by Deb Guin.

No tracking: SeePDF has no accounts, ads or analytics, and Deb Guin receives no document data. The only network use is the optional update check (Settings, Check for updates). When it is on, the app asks the SeePDF update service, hosted on Cloudflare, for the latest version number. Your IP address is visible to that service as with any web request. No documents, file names, device identifiers or settings are sent.

Stored on your device: settings; names, locations, page counts and last pages of recent files; a temporary working copy of the open PDF (a decrypted copy for password-protected files). Passwords are not saved.

Photos taken for scanning are saved to your device gallery and stay there until you delete them. Gallery apps may back them up under their own policies.

Sharing, printing and the camera hand content to the app or service you choose, under its policy.

Deletion: long-press a recent file to remove it, or clear the app's storage or uninstall. PDFs and photos you saved are not removed.

Questions or requests: $CONTACT
""".trim()

private val terms = """
Effective 15 December 2026. By using SeePDF you accept these terms.

The software is provided by Deb Guin under the MIT License, which also governs copying and modification. Nothing here limits those rights.

Your files remain yours. You are responsible for having the right to open, edit, sign and share them, including password-protected files.

A drawn signature is an image, not a certificate-based digital signature. Its legal validity is not guaranteed.

Editing saves pages as images and may remove text, links and form fields. Keep your originals.

The app is provided as is, without warranty. To the extent the law permits, Deb Guin is not liable for loss or damage arising from its use. Rights you have under law that cannot be excluded still apply.

These terms are governed by the laws of India. Contact: $CONTACT
""".trim()

fun Activity.showLegal() {
    val pages = listOf(
        "Privacy Policy" to privacy,
        "Terms of Service" to terms,
        "Licences" to listOf("LICENSE", "THIRD_PARTY_NOTICES.txt").joinToString("\n\n") { assets.open(it).bufferedReader().readText() }
    )
    AlertDialog.Builder(this).setTitle("About SeePDF")
        .setItems(pages.map { it.first }.toTypedArray()) { _, i ->
            AlertDialog.Builder(this).setTitle(pages[i].first).setMessage(pages[i].second).setPositiveButton("Close", null).show()
        }
        .show()
}
