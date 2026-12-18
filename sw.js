const CACHE_VERSION = 'v6';
const CACHE_NAME = `SeePDF${CACHE_VERSION}`;
const SHARE_INBOX_CACHE = 'share-inbox';

const PRECACHE_URLS = [
  '/',
  '/privacy/',
  '/terms/',
  '/manifest.webmanifest',
  '/css/style.css',
  '/js/app.js',
  '/js/navigation.js',
  '/js/viewer.js',
  '/js/search.js',
  '/js/storage.js',
  '/js/fileValidation.js',
  '/js/zoom.js',
  '/js/pwa.js',
  '/js/tour.js',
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

  if (event.request.method === 'POST' && url.pathname === '/share-target.html') {
    event.respondWith(handleShareTarget(event.request));
    return;
  }

  if (event.request.method !== 'GET') return;


  event.respondWith(
    caches.match(event.request).then((cached) => {
      if (cached) return cached;
      return fetch(event.request).catch(() => {
        if (event.request.mode === 'navigate') {
          return caches.match('/');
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
  }
  return Response.redirect('/', 303);
}
