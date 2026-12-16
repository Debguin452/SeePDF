# SeePDF

Instant, offline-first PDF viewer. Vanilla JS, PDF.js, no framework, no backend.

## Run tests (TDD)

```
npm install
npm test
```

Tests use, Node's built-in test runner (`node --test`), no test framework dependency.
Covers: navigation, lazy-render priority/queue, search, recent-files storage, PDF
signature/size validation, manifest validity.

## Local preview

Any static file server works, e.g.:

```
npx serve .
```

Service workers require either `localhost` or HTTPS, so a plain `file://` open
won't register the SW (the app still works, just without offline caching until
served over http/https).

## What's implemented

- Open a local PDF (file picker or drag-and-drop)
- Continuous vertical scroll, lazy page rendering (IntersectionObserver +
  a priority queue — only visible + nearby pages are ever rendered; a 500-page
  PDF does not trigger 500 canvas renders)
- Pinch-to-zoom, double-tap zoom, +/- zoom buttons
- Text search across the whole document, next/prev match
- Remembers reading position per file (IndexedDB, metadata only — **file bytes
  are never stored**, only name/size/page)
- Installable PWA, offline app shell (service worker precaches the shell +
  vendored PDF.js)
- Android Web Share Target (share a PDF from another app into this one)
- Light/dark/system theme, solid yellow accent (`#FACC15`), zero gradients,
  system fonts only
- Auto-hiding toolbar, CSS-driven (not JS-timeline) transitions so an
  interrupted animation resumes from its current state instead of restarting

## Known limitation: Android "Open with" / default PDF app

Chrome for Android does not support the `file_handlers` manifest member the
way desktop Chromium does, so this PWA **cannot currently register itself as
the system default PDF opener on Android**. `file_handlers` is declared in
the manifest for desktop Chromium/ChromeOS, and Web Share Target covers the
"share a PDF into the app" path on Android — but true "tap a PDF in Downloads
→ opens in this app" requires wrapping the PWA in a small Android Trusted Web
Activity (TWA) with an intent filter for `application/pdf`. That's a separate,
optional Android-project step; the web app itself needs no changes for it.

## Project structure

```
index.html            single-page app shell (home + viewer + settings)
manifest.webmanifest   PWA manifest (icons, share_target, file_handlers)
sw.js                  service worker: app-shell cache + share-target handling
css/style.css          all styles — CSS vars for theme, solid colors only
js/
  navigation.js        pure page-nav logic            (tested)
  viewer.js             rendering, zoom and gestures
  search.js            pure text search over pages     (tested)
  storage.js           recent-files metadata storage   (tested, IDB injected)
  fileValidation.js    PDF signature/size validation   (tested)
  app.js               DOM/PDF.js wiring (not unit tested — integration glue)
  pwa.js               SW registration, install prompt, share/launch intake
vendor/pdfjs/          PDF.js, vendored (no CDN at runtime)
icons/                 solid-yellow PDF icon, all required sizes
tests/                 node:test suites for every pure module above
```

The render engine (`renderer.js`) and navigation (`navigation.js`) have zero
DOM or PDF.js dependencies by design — `app.js` is the only file that wires
them to the browser. That's what keeps them unit-testable and what makes
future rendering changes low-risk.

## Android

The native app is in `android/`. Push a tag such as `v1.1` to publish a signed APK under Releases. This needs the `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` repository secrets.

## Developers

See `API.md` for the Android intents.

## Legal

MIT License, Copyright (c) 2026 Deb Guin. See `LICENSE` and `THIRD_PARTY_NOTICES.txt`.
