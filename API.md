# SeePDF developer API (Android)

SeePDF has no internet permission. Everything below runs on the device.

## View a PDF

```kotlin
val intent = Intent(Intent.ACTION_VIEW)
    .setDataAndType(uri, "application/pdf")
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    .setPackage("io.github.debguin452.seepdf")
    .putExtra("page", 4)
    .putExtra("password", "secret")
startActivity(intent)
```

| Extra | Type | Meaning |
| --- | --- | --- |
| `page` | Int | Zero-based page to open on |
| `password` | String | Password for an encrypted PDF |

`ACTION_SEND` with `application/pdf` also opens a file.

## Create a PDF from images

```kotlin
val intent = Intent("io.github.debguin452.seepdf.action.CREATE_PDF")
    .setPackage("io.github.debguin452.seepdf")
    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, second))
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
launcher.launch(intent)
```

Images become pages in the order given. The user can reorder, rotate, filter, sign and watermark them, then saves the PDF. The result is `RESULT_OK` with the saved PDF's `Uri` in `data`.

## Notes

- Grant read access to every `Uri` you pass. SeePDF cannot read files it was not given.
- Callers cannot read or change the user's settings.
- Saving rasterises pages. Keep originals.

## Update API

`GET /api/version` returns the latest published release as JSON:

```json
{ "version": "1.3.0", "url": "https://github.com/...", "apk": "https://github.com/.../SeePDF.apk", "notes": "...", "published": "..." }
```

It is served by Cloudflare Pages Functions (`functions/api/version.js`, shared code in `functions/_lib/`, headers and CORS in `functions/_middleware.js`) and cached for five minutes. Set `GITHUB_TOKEN` as a Pages secret if you hit GitHub's rate limit. The app uses `https://seepdf.pages.dev/api/version` by default. Set the repository variable `UPDATE_URL` to use a different address.
