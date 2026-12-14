// Lightweight metadata storage for "recent documents" and reading
// position. Deliberately never stores file bytes — only name, size,
// and page position — per the privacy requirement in the project spec.
// The real backend (IndexedDB) is injected so this stays unit-testable.

export function buildRecentEntry({ name, size, lastPage, totalPages }) {
  return {
    name,
    size,
    lastPage,
    totalPages,
    openedAt: Date.now(),
  };
}

export function trimRecentList(list, limit) {
  if (list.length <= limit) return list;
  return [...list].sort((a, b) => b.openedAt - a.openedAt).slice(0, limit);
}

/**
 * Checks the first bytes of a file for the PDF magic header "%PDF-".
 * This is a fast, synchronous first line of defense before handing the
 * file to PDF.js, so obviously-invalid files fail fast with a clear
 * message instead of a confusing parser error.
 */
export function isValidPdfSignature(arrayBuffer) {
  if (!arrayBuffer || arrayBuffer.byteLength < 5) return false;
  const bytes = new Uint8Array(arrayBuffer.slice(0, 5));
  const header = String.fromCharCode(...bytes);
  return header === '%PDF-';
}

/**
 * Backend contract: { getAll(): Promise<Entry[]>, putAll(Entry[]): Promise<void> }
 * In the browser this is implemented over IndexedDB (see pwa.js /
 * app.js wiring); in tests it's a plain in-memory array.
 */
export class RecentFilesStore {
  constructor(backend, { limit = 10 } = {}) {
    this.backend = backend;
    this.limit = limit;
  }

  async list() {
    const all = await this.backend.getAll();
    return [...all].sort((a, b) => b.openedAt - a.openedAt);
  }

  async add(meta) {
    const all = await this.backend.getAll();
    const entry = buildRecentEntry(meta);
    const filtered = all.filter((e) => e.name !== entry.name);
    const next = trimRecentList([entry, ...filtered], this.limit);
    await this.backend.putAll(next);
    return entry;
  }

  async updatePosition(name, lastPage) {
    const all = await this.backend.getAll();
    const next = all.map((e) => (e.name === name ? { ...e, lastPage } : e));
    await this.backend.putAll(next);
  }
}

/**
 * Real IndexedDB-backed implementation used in the browser. Not unit
 * tested directly (it needs a browser), but it implements the same
 * backend contract exercised by storage.test.js above.
 */
export function createIndexedDbBackend(dbName = 'pdf-viewer', storeName = 'recent') {
  function withStore(mode, fn) {
    return new Promise((resolve, reject) => {
      const req = indexedDB.open(dbName, 1);
      req.onupgradeneeded = () => {
        req.result.createObjectStore(storeName, { keyPath: 'name' });
      };
      req.onerror = () => reject(req.error);
      req.onsuccess = () => {
        const db = req.result;
        const tx = db.transaction(storeName, mode);
        const store = tx.objectStore(storeName);
        const result = fn(store);
        tx.oncomplete = () => resolve(result);
        tx.onerror = () => reject(tx.error);
      };
    });
  }

  return {
    async getAll() {
      return withStore('readonly', (store) => {
        return new Promise((resolve, reject) => {
          const req = store.getAll();
          req.onsuccess = () => resolve(req.result || []);
          req.onerror = () => reject(req.error);
        });
      }).then((p) => p);
    },
    async putAll(entries) {
      return withStore('readwrite', (store) => {
        store.clear();
        for (const e of entries) store.put(e);
      });
    },
  };
}
