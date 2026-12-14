// Lazy-rendering engine for the PDF canvas pipeline.
// Pure logic only — no canvas/DOM calls here, so it's unit-testable
// without a browser. app.js wires this to actual PDF.js render calls.

export const PRIORITY = { HIGH: 'high', MEDIUM: 'medium', LOW: 'low' };

/**
 * Decide which pages deserve rendering right now, and at what priority.
 * - visible pages: HIGH
 * - pages within `adjacent` of any visible page: MEDIUM
 * - pages within `adjacent + lookahead` of any visible page: LOW
 * - everything else: absent from the result (not rendered)
 */
export function computePagePriorities({ visible, total, adjacent = 1, lookahead = 2 }) {
  const priorities = {};
  const clamp = (n) => Math.min(Math.max(n, 1), total);

  const setIfHigherPriority = (page, level) => {
    if (page < 1 || page > total) return;
    const rank = { high: 3, medium: 2, low: 1 };
    const existing = priorities[page];
    if (!existing || rank[level] > rank[existing]) {
      priorities[page] = level;
    }
  };

  for (const v of visible) {
    setIfHigherPriority(v, PRIORITY.HIGH);
    for (let d = 1; d <= adjacent; d++) {
      setIfHigherPriority(clamp(v - d), PRIORITY.MEDIUM);
      setIfHigherPriority(clamp(v + d), PRIORITY.MEDIUM);
    }
    for (let d = adjacent + 1; d <= adjacent + lookahead; d++) {
      setIfHigherPriority(clamp(v - d), PRIORITY.LOW);
      setIfHigherPriority(clamp(v + d), PRIORITY.LOW);
    }
  }
  return priorities;
}

/**
 * Of the currently-rendered pages, which are now far enough from the
 * visible range that their canvases should be released to free memory.
 */
export function pagesToRelease({ rendered, visible, keepRadius = 2 }) {
  const minVisible = Math.min(...visible);
  const maxVisible = Math.max(...visible);
  const release = new Set();
  for (const page of rendered) {
    const distance = page < minVisible ? minVisible - page : page > maxVisible ? page - maxVisible : 0;
    if (distance > keepRadius) release.add(page);
  }
  return release;
}

/**
 * Update a "currently visible pages" set from IntersectionObserver
 * entries alone, in O(entries) time. This replaces recomputing
 * getBoundingClientRect() for every page in the document on every
 * scroll tick — the thing that made large PDFs lag — with an update
 * that costs only as much as the pages whose visibility actually
 * changed, regardless of how many pages the document has.
 * Returns a new Set; does not mutate the input.
 */
export function applyIntersectionEntries(visibleSet, entries) {
  const next = new Set(visibleSet);
  for (const { page, isIntersecting } of entries) {
    if (isIntersecting) next.add(page);
    else next.delete(page);
  }
  return next;
}

/**
 * A small concurrency-limited task queue, keyed so pending (not yet
 * started) tasks can be cancelled — this is how we avoid rendering
 * pages the user has already scrolled past.
 */
export class RenderQueue {
  constructor({ concurrency = 2 } = {}) {
    this.concurrency = concurrency;
    this._active = 0;
    this._pending = []; // { key, task, resolve, reject, cancelled }
  }

  add(key, task) {
    return new Promise((resolve, reject) => {
      const entry = { key, task, resolve, reject, cancelled: false };
      this._pending.push(entry);
      this._drain();
    });
  }

  cancel(key) {
    for (const entry of this._pending) {
      if (entry.key === key && !entry.started) {
        entry.cancelled = true;
      }
    }
  }

  _drain() {
    while (this._active < this.concurrency) {
      const entry = this._pending.find((e) => !e.started && !e.cancelled);
      if (!entry) return;
      entry.started = true;
      this._active++;
      this._pending = this._pending.filter((e) => e !== entry || e.started);
      entry
        .task()
        .then((result) => {
          this._active--;
          entry.resolve(result);
          this._drain();
        })
        .catch((err) => {
          this._active--;
          entry.reject(err);
          this._drain();
        });
    }
  }
}
