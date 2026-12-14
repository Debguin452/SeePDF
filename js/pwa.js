export function registerServiceWorker() {
  if (!('serviceWorker' in navigator)) return;
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch((err) => {
      console.warn('Service worker registration failed', err);
    });
  });
}

export function initInstallPrompt(pillEl) {
  if (/Android/i.test(navigator.userAgent)) {
    pillEl.hidden = false;
    pillEl.addEventListener('click', () => {
      location.href = 'https://github.com/Debguin452/SeePDF/releases/latest/download/SeePDF.apk';
    });
    return;
  }

  let deferredPrompt = null;

  window.addEventListener('beforeinstallprompt', (e) => {
    e.preventDefault();
    deferredPrompt = e;
    pillEl.hidden = false;
  });

  pillEl.addEventListener('click', async () => {
    if (!deferredPrompt) return;
    deferredPrompt.prompt();
    await deferredPrompt.userChoice;
    deferredPrompt = null;
    pillEl.hidden = true;
  });

  window.addEventListener('appinstalled', () => {
    pillEl.hidden = true;
  });
}

/**
 * Web Share Target: the service worker intercepts the POST to
 * /share-target.html, stashes the shared PDF bytes in the Cache API
 * (a one-shot inbox, not the permanent "recent files" store), and
 * redirects here. We pick it up once and clear it so it isn't reopened
 * on a later normal launch.
 */
export async function consumeSharedFile() {
  if (!('caches' in window)) return null;
  try {
    const cache = await caches.open('share-inbox');
    const res = await cache.match('/shared-pdf');
    if (!res) return null;
    const blob = await res.blob();
    await cache.delete('/shared-pdf');
    const name = res.headers.get('X-Shared-Filename') || 'shared.pdf';
    return new File([blob], name, { type: 'application/pdf' });
  } catch {
    return null;
  }
}

/**
 * Desktop/Android file_handlers: when the OS launches the installed
 * PWA to open a .pdf, the File Handling API exposes it via
 * window.launchQueue (Chromium only; absent elsewhere, which is fine —
 * the in-app "Open PDF" button always works as a fallback).
 */
export function consumeLaunchFile() {
  return new Promise((resolve) => {
    if (!('launchQueue' in window)) {
      resolve(null);
      return;
    }
    window.launchQueue.setConsumer(async (launchParams) => {
      if (!launchParams.files || !launchParams.files.length) {
        resolve(null);
        return;
      }
      const handle = launchParams.files[0];
      const file = await handle.getFile();
      resolve(file);
    });
    // If no launch event fires quickly, resolve null so boot() doesn't hang.
    setTimeout(() => resolve(null), 300);
  });
}
