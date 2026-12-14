// Versioned cache name — bump CACHE_VERSION on every deploy that
// changes any precached file, so clients pick up the new assets
// instead of serving stale ones forever.
const CACHE_VERSION = 'v2';
const CACHE_NAME = `SeePDF${CACHE_VERSION}`;
const SHARE_INBOX_CACHE = 'share-inbox';

// Everything the app needs to run fully offline. PDF.js and its
// worker are vendored locally and precached here too — no runtime
// CDN dependency, per the project's offline requirement.
const PRECACHE_URLS = [
  '/',
  '/index.html',
  '/manifest.webmanifest',
  '/share-target.html',
  '/css/style.css',
  '/js/app.js',
  '/js/navigation.js',
  '/js/renderer.js',
  '/js/search.js',
  '/js/storage.js',
  '/js/fileValidation.js',
  '/js/zoom.js',
  '/js/pwa.js',
  '/vendor/pdfjs/pdf.min.mjs',
  '/vendor/pdfjs/pdf.worker.min.mjs',
  '/icons/icon-192.png',
  '/icons/icon-512.png',
  '/icons/icon-192-maskable.png',
  '/icons/icon-512-maskable.png',
  '/icons/favicon.svg',
  '/icons/apple-touch-icon.png',
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then((cache) => cache.addAll(PRECACHE_URLS))
      .then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) =>
        Promise.all(
          keys
            .filter((k) => k !== CACHE_NAME && k !== SHARE_INBOX_CACHE)
            .map((k) => caches.delete(k))
        )
      )
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const url = new URL(event.request.url);

  // Web Share Target: Android hands us a POST with the shared PDF.
  // We can't "open" it directly from a service worker, so we stash the
  // bytes in a cache the page reads on load, then redirect to a normal
  // GET so the browser's navigation completes cleanly.
  if (event.request.method === 'POST' && url.pathname === '/share-target.html') {
    event.respondWith(handleShareTarget(event.request));
    return;
  }

  if (event.request.method !== 'GET') return;

  // Never cache the user's own PDF documents — only the app shell.
  // (PDFs are opened via local File/Blob APIs and never touch this
  // cache or the network.)

  event.respondWith(
    caches.match(event.request).then((cached) => {
      if (cached) return cached;
      return fetch(event.request).catch(() => {
        if (event.request.mode === 'navigate') {
          return caches.match('/index.html');
        }
        return new Response('Offline and not cached.', { status: 503 });
      });
    })
  );
});

async function handleShareTarget(request) {
  try {
    const formData = await request.formData();
    const file = formData.get('file');
    if (file) {
      const cache = await caches.open(SHARE_INBOX_CACHE);
      const response = new Response(file, {
        headers: { 'X-Shared-Filename': file.name || 'shared.pdf' },
      });
      await cache.put('/shared-pdf', response);
    }
  } catch (err) {
    // If parsing fails, just fall through to the redirect — the app
    // shows its normal "open a file" screen.
  }
  return Response.redirect('/index.html', 303);
}
