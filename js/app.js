import * as pdfjsLib from '../vendor/pdfjs/pdf.min.mjs';
import { nextPage, prevPage, goToPage, clampPage } from './navigation.js';
import { computePagePriorities, pagesToRelease, RenderQueue, applyIntersectionEntries } from './renderer.js';
import { searchPages, nextMatch, prevMatch } from './search.js';
import { RecentFilesStore, createIndexedDbBackend } from './storage.js';
import { validatePdfFile, FileValidationError } from './fileValidation.js';
import { nextScale, pinchScale, previewTransformFactor } from './zoom.js';
import { registerServiceWorker, initInstallPrompt, consumeSharedFile, consumeLaunchFile } from './pwa.js';

pdfjsLib.GlobalWorkerOptions.workerSrc = new URL('../vendor/pdfjs/pdf.worker.min.mjs', import.meta.url).href;

const $ = (id) => document.getElementById(id);

const els = {
  home: $('home'),
  viewer: $('viewer'),
  openBtn: $('open-btn'),
  fileInput: $('file-input'),
  dropzone: $('dropzone'),
  recentList: $('recent-list'),
  installPill: $('install-pill'),
  settingsBtn: $('settings-btn'),
  backBtn: $('back-btn'),
  filename: $('pdf-filename'),
  searchBtn: $('search-btn'),
  moreBtn: $('more-btn'),
  moreMenu: $('more-menu'),
  moreShareBtn: $('more-share-btn'),
  searchBar: $('search-bar'),
  searchInput: $('search-input'),
  searchCount: $('search-count'),
  searchPrev: $('search-prev'),
  searchNext: $('search-next'),
  searchClose: $('search-close'),
  scroll: $('pdf-scroll'),
  pagesContainer: $('pdf-pages'),
  toolbarTop: $('toolbar-top'),
  toolbarBottom: $('toolbar-bottom'),
  prevPageBtn: $('prev-page-btn'),
  nextPageBtn: $('next-page-btn'),
  pageIndicator: $('page-indicator'),
  zoomInBtn: $('zoom-in-btn'),
  zoomOutBtn: $('zoom-out-btn'),
  sheetBackdrop: $('sheet-backdrop'),
  sheet: $('settings-sheet'),
  errorToast: $('error-toast'),
};

const recentStore = new RecentFilesStore(createIndexedDbBackend(), { limit: 10 });
const renderQueue = new RenderQueue({ concurrency: 2 });

const state = {
  pdfDoc: null,
  currentFile: null,
  fileMeta: null,
  currentPage: 1,
  totalPages: 1,
  scale: 1,
  baseScale: 1,
  committedScale: 0, // scale pages are actually rendered at right now
  visiblePages: new Set(), // kept in sync incrementally — never rescanned in full
  zoomMode: 'fit-width',
  theme: 'system',
  keepAwake: false,
  renderedPages: new Set(), // page -> canvas rendered
  pageTextCache: new Map(), // page -> extracted text (for search)
  searchResults: [],
  searchIndex: -1,
  wakeLock: null,
  toolbarsVisible: true,
};

// ---------- Screen transitions (resumable: driven by CSS classes, not JS timelines) ----------

function showScreen(target) {
  const screens = [els.home, els.viewer];
  for (const s of screens) {
    if (s === target) {
      s.hidden = false;
      s.classList.add('is-entering');
      // force reflow so the transition runs from the entering state
      void s.offsetWidth;
      s.classList.remove('is-entering');
      s.classList.remove('is-leaving');
    } else if (!s.hidden) {
      s.classList.add('is-leaving');
      const onEnd = () => {
        s.hidden = true;
        s.classList.remove('is-leaving');
        s.removeEventListener('transitionend', onEnd);
      };
      s.addEventListener('transitionend', onEnd);
    }
  }
}

function showError(message) {
  els.errorToast.textContent = message;
  els.errorToast.classList.add('is-visible');
  clearTimeout(showError._t);
  showError._t = setTimeout(() => els.errorToast.classList.remove('is-visible'), 3000);
}

// ---------- Opening a PDF ----------

async function openPdfFromArrayBuffer(arrayBuffer, meta) {
  const validation = validatePdfFile(meta, arrayBuffer);
  if (!validation.valid) {
    showError(new FileValidationError(validation.reason).message);
    return;
  }

  // Cancel any in-flight rendering from a previous document.
  teardownCurrentDocument();

  try {
    const loadingTask = pdfjsLib.getDocument({ data: arrayBuffer.slice(0) });
    const pdfDoc = await loadingTask.promise;
    state.pdfDoc = pdfDoc;
    state.fileMeta = meta;
    state.totalPages = pdfDoc.numPages;

    const saved = await findRecentEntry(meta.name);
    state.currentPage = clampPage(saved?.lastPage || 1, state.totalPages);

    els.filename.textContent = meta.name;
    buildPageShells();
    showScreen(els.viewer);
    await layoutAndRenderVisible();
    scrollToPage(state.currentPage, { instant: true });
    updatePageIndicator();

    await recentStore.add({
      name: meta.name,
      size: meta.size,
      lastPage: state.currentPage,
      totalPages: state.totalPages,
    });
    renderRecentList();
  } catch (err) {
    console.error(err);
    showError('This PDF could not be opened. It may be corrupted or password-protected.');
  }
}

async function findRecentEntry(name) {
  try {
    const list = await recentStore.list();
    return list.find((e) => e.name === name);
  } catch {
    return null;
  }
}

function teardownCurrentDocument() {
  if (state.pdfDoc) {
    try {
      state.pdfDoc.destroy();
    } catch {
      /* ignore */
    }
  }
  state.pdfDoc = null;
  state.renderedPages.clear();
  state.pageTextCache.clear();
  state.searchResults = [];
  state.searchIndex = -1;
  els.pagesContainer.innerHTML = '';
}

// ---------- Page shells + lazy rendering ----------

function buildPageShells() {
  els.pagesContainer.innerHTML = '';
  for (let i = 1; i <= state.totalPages; i++) {
    const wrap = document.createElement('div');
    wrap.className = 'pdf-page';
    wrap.dataset.page = String(i);
    wrap.style.width = '1px'; // real size set after first page's viewport is known
    wrap.style.height = '1px';
    els.pagesContainer.appendChild(wrap);
  }
}

async function layoutAndRenderVisible() {
  // Use the first page's viewport to size every shell up front (most
  // PDFs are uniform page size), so scroll height is stable and jumping
  // to a page doesn't require every page to be rendered first.
  const first = await state.pdfDoc.getPage(1);
  const viewport = first.getViewport({ scale: 1 });
  state.baseScale = computeFitWidthScale(viewport.width);
  state.scale = state.baseScale;
  state.committedScale = state.baseScale;
  applyScaleToShells(viewport);
  renderVisiblePages();
  setupIntersectionObserver();
}

function computeFitWidthScale(pdfWidth) {
  const available = els.scroll.clientWidth - 16;
  return Math.max(0.1, available / pdfWidth);
}

function applyScaleToShells(viewport) {
  const w = viewport.width * state.scale;
  const h = viewport.height * state.scale;
  for (const shell of els.pagesContainer.children) {
    shell.style.width = w + 'px';
    shell.style.height = h + 'px';
  }
}

let observer = null;
function setupIntersectionObserver() {
  if (observer) observer.disconnect();
  state.visiblePages = new Set();
  observer = new IntersectionObserver(
    (entries) => {
      // O(entries) update, never a full re-scan of every page shell —
      // this is what keeps scrolling smooth on large documents.
      const changes = entries.map((e) => ({
        page: Number(e.target.dataset.page),
        isIntersecting: e.isIntersecting,
      }));
      state.visiblePages = applyIntersectionEntries(state.visiblePages, changes);
      scheduleRenderPass();
    },
    { root: els.scroll, rootMargin: '800px 0px', threshold: 0.01 }
  );
  for (const shell of els.pagesContainer.children) observer.observe(shell);
}

let renderPassScheduled = false;
function scheduleRenderPass() {
  if (renderPassScheduled) return;
  renderPassScheduled = true;
  requestAnimationFrame(() => {
    renderPassScheduled = false;
    renderVisiblePages();
  });
}

function getVisiblePageNumbers() {
  return state.visiblePages.size ? [...state.visiblePages] : [state.currentPage];
}

function renderVisiblePages() {
  const visible = getVisiblePageNumbers();
  if (visible.length) {
    const sorted = [...visible].sort((a, b) => a - b);
    state.currentPage = sorted[Math.floor(sorted.length / 2)];
    updatePageIndicator();
    recentStore.updatePosition(state.fileMeta.name, state.currentPage).catch(() => {});
  }

  const priorities = computePagePriorities({
    visible,
    total: state.totalPages,
    adjacent: 1,
    lookahead: 2,
  });

  for (const [pageStr, priority] of Object.entries(priorities)) {
    const page = Number(pageStr);
    if (state.renderedPages.has(page)) continue;
    renderQueue.add(page, () => renderPage(page, priority));
  }

  const toRelease = pagesToRelease({ rendered: state.renderedPages, visible, keepRadius: 4 });
  for (const page of toRelease) releasePage(page);
}

async function renderPage(pageNum, priority) {
  if (state.renderedPages.has(pageNum)) return;
  const shell = els.pagesContainer.children[pageNum - 1];
  if (!shell) return;
  shell.classList.add('is-loading');
  try {
    const page = await state.pdfDoc.getPage(pageNum);
    const dpr = Math.min(2, window.devicePixelRatio || 1);
    const logicalViewport = page.getViewport({ scale: state.scale }); // CSS-pixel size, always
    let renderScale = state.scale * dpr;
    const rawViewport = page.getViewport({ scale: renderScale });
    const MAX_CANVAS_DIMENSION = 3000; // perf safety net at extreme zoom
    const overshoot = Math.max(rawViewport.width, rawViewport.height) / MAX_CANVAS_DIMENSION;
    if (overshoot > 1) renderScale /= overshoot;
    const viewport = page.getViewport({ scale: renderScale });
    const canvas = document.createElement('canvas');
    canvas.width = viewport.width;
    canvas.height = viewport.height;
    canvas.style.width = logicalViewport.width + 'px';
    canvas.style.height = logicalViewport.height + 'px';
    const ctx = canvas.getContext('2d');
    const renderTask = page.render({ canvasContext: ctx, viewport });
    await renderTask.promise;

    shell.innerHTML = '';
    shell.appendChild(canvas);
    shell.classList.remove('is-loading');
    state.renderedPages.add(pageNum);

    if (priority === 'high' || priority === 'medium') {
      extractTextForPage(pageNum, page).catch(() => {});
    }
  } catch (err) {
    shell.classList.remove('is-loading');
  }
}

async function extractTextForPage(pageNum, page) {
  if (state.pageTextCache.has(pageNum)) return;
  const content = await page.getTextContent();
  const text = content.items.map((i) => i.str).join(' ');
  state.pageTextCache.set(pageNum, text);
}

function releasePage(pageNum) {
  const shell = els.pagesContainer.children[pageNum - 1];
  if (shell) shell.innerHTML = '';
  state.renderedPages.delete(pageNum);
  renderQueue.cancel(pageNum);
}

function scrollToPage(pageNum, { instant } = {}) {
  const shell = els.pagesContainer.children[pageNum - 1];
  if (!shell) return;
  els.scroll.scrollTo({ top: shell.offsetTop - 8, behavior: instant ? 'auto' : 'smooth' });
}

function updatePageIndicator() {
  els.pageIndicator.textContent = `${state.currentPage} / ${state.totalPages}`;
}

// ---------- Navigation ----------

els.prevPageBtn.addEventListener('click', () => {
  state.currentPage = prevPage(state.currentPage, state.totalPages);
  scrollToPage(state.currentPage);
  updatePageIndicator();
});

els.nextPageBtn.addEventListener('click', () => {
  state.currentPage = nextPage(state.currentPage, state.totalPages);
  scrollToPage(state.currentPage);
  updatePageIndicator();
});

// ---------- Zoom ----------
//
// The thing that made zoom feel laggy was re-rendering every PDF
// canvas on every pinch-move frame. Instead: a pinch/step only updates
// a cheap CSS transform on the already-rendered pages (instant, free)
// and the real re-render (which re-layouts shells and redraws
// canvases at the new resolution) is committed once, after a short
// pause or when the gesture ends.

let zoomCommitTimer = null;

function previewZoom() {
  const factor = previewTransformFactor(state.scale, state.committedScale);
  els.pagesContainer.style.transformOrigin = 'top center';
  els.pagesContainer.style.transition = 'transform 100ms ease';
  els.pagesContainer.style.transform = `scale(${factor})`;
}

function scheduleZoomCommit(delay = 220) {
  clearTimeout(zoomCommitTimer);
  zoomCommitTimer = setTimeout(commitZoom, delay);
}

async function commitZoom() {
  clearTimeout(zoomCommitTimer);
  if (!state.pdfDoc) return;
  els.pagesContainer.style.transition = '';
  els.pagesContainer.style.transform = '';
  const first = await state.pdfDoc.getPage(1);
  const viewport = first.getViewport({ scale: 1 });
  applyScaleToShells(viewport);
  state.committedScale = state.scale;
  const toRerender = [...state.renderedPages];
  for (const p of toRerender) releasePage(p);
  renderVisiblePages();
}

function stepZoom(delta) {
  state.scale = nextScale(state.scale, delta);
  previewZoom();
  scheduleZoomCommit();
}

els.zoomInBtn.addEventListener('click', () => stepZoom(0.25));
els.zoomOutBtn.addEventListener('click', () => stepZoom(-0.25));

// Pinch-to-zoom (two-pointer) and double-tap zoom.
(function setupTouchZoom() {
  let gestureStartDistance = null;
  let gestureStartScale = 1;

  els.scroll.addEventListener(
    'touchstart',
    (e) => {
      if (e.touches.length === 2) {
        gestureStartDistance = distanceBetween(e.touches[0], e.touches[1]);
        gestureStartScale = state.scale;
        clearTimeout(zoomCommitTimer);
      }
    },
    { passive: true }
  );

  els.scroll.addEventListener(
    'touchmove',
    (e) => {
      if (e.touches.length === 2 && gestureStartDistance) {
        const d = distanceBetween(e.touches[0], e.touches[1]);
        state.scale = pinchScale(gestureStartScale, d / gestureStartDistance);
        previewZoom(); // instant visual feedback, no canvas re-render mid-gesture
      }
    },
    { passive: true }
  );

  els.scroll.addEventListener('touchend', (e) => {
    if (e.touches.length < 2 && gestureStartDistance) {
      gestureStartDistance = null;
      commitZoom(); // commit immediately on release — no debounce delay
    }
  });

  let lastTap = 0;
  els.scroll.addEventListener('touchend', (e) => {
    const now = Date.now();
    if (now - lastTap < 300) {
      state.scale = nextScale(state.scale, state.scale < 1.5 ? 0.5 : -0.5);
      previewZoom();
      commitZoom();
    }
    lastTap = now;
  });

  function distanceBetween(a, b) {
    return Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY);
  }
})();

// ---------- Toolbar auto-hide ----------

function setToolbarsVisible(visible) {
  state.toolbarsVisible = visible;
  els.toolbarTop.classList.toggle('is-hidden', !visible);
  els.toolbarBottom.classList.toggle('is-hidden', !visible);
}

els.scroll.addEventListener('click', () => setToolbarsVisible(!state.toolbarsVisible));

// ---------- Search ----------

els.searchBtn.addEventListener('click', () => {
  closeMoreMenu();
  els.searchBar.classList.add('is-open');
  els.searchInput.focus();
});

els.searchClose.addEventListener('click', (e) => {
  e.preventDefault();
  closeSearch();
});

function closeSearch() {
  els.searchInput.blur(); // mobile keyboards can otherwise eat the first tap on anything nearby
  els.searchBar.classList.remove('is-open');
  state.searchResults = [];
  state.searchIndex = -1;
  els.searchCount.textContent = '';
}

document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    if (els.searchBar.classList.contains('is-open')) closeSearch();
    else if (els.moreMenu.classList.contains('is-open')) closeMoreMenu();
  }
});

async function ensureAllTextExtracted() {
  for (let p = 1; p <= state.totalPages; p++) {
    if (state.pageTextCache.has(p)) continue;
    try {
      const page = await state.pdfDoc.getPage(p);
      await extractTextForPage(p, page);
    } catch {
      /* skip unreadable page */
    }
  }
}

let searchDebounce;
els.searchInput.addEventListener('input', () => {
  clearTimeout(searchDebounce);
  searchDebounce = setTimeout(runSearch, 250);
});

async function runSearch() {
  const query = els.searchInput.value;
  if (!query.trim()) {
    state.searchResults = [];
    els.searchCount.textContent = '';
    return;
  }
  await ensureAllTextExtracted();
  const pageTexts = [];
  for (let p = 1; p <= state.totalPages; p++) pageTexts[p - 1] = state.pageTextCache.get(p) || '';
  state.searchResults = searchPages(pageTexts, query);
  state.searchIndex = state.searchResults.length ? 0 : -1;
  updateSearchCount();
  if (state.searchIndex >= 0) jumpToSearchResult();
}

function updateSearchCount() {
  els.searchCount.textContent = state.searchResults.length
    ? `${state.searchIndex + 1}/${state.searchResults.length}`
    : 'No results';
}

function jumpToSearchResult() {
  const match = state.searchResults[state.searchIndex];
  if (!match) return;
  state.currentPage = match.page;
  scrollToPage(match.page);
  updatePageIndicator();
}

els.searchNext.addEventListener('click', () => {
  state.searchIndex = nextMatch(state.searchResults, state.searchIndex);
  updateSearchCount();
  jumpToSearchResult();
});

els.searchPrev.addEventListener('click', () => {
  state.searchIndex = prevMatch(state.searchResults, state.searchIndex);
  updateSearchCount();
  jumpToSearchResult();
});

// ---------- More menu (the three-dot button) ----------

els.moreBtn.addEventListener('click', (e) => {
  e.stopPropagation();
  if (els.moreMenu.classList.contains('is-open')) closeMoreMenu();
  else openMoreMenu();
});

document.addEventListener('click', (e) => {
  if (!els.moreMenu.classList.contains('is-open')) return;
  if (e.target === els.moreBtn || els.moreBtn.contains(e.target)) return;
  if (els.moreMenu.contains(e.target)) return;
  closeMoreMenu();
});

function openMoreMenu() {
  els.moreShareBtn.hidden = !navigator.share;
  els.moreMenu.hidden = false;
  void els.moreMenu.offsetWidth;
  els.moreMenu.classList.add('is-open');
  els.moreBtn.setAttribute('aria-expanded', 'true');
}

function closeMoreMenu() {
  els.moreMenu.classList.remove('is-open');
  els.moreBtn.setAttribute('aria-expanded', 'false');
  setTimeout(() => {
    if (!els.moreMenu.classList.contains('is-open')) els.moreMenu.hidden = true;
  }, 180);
}

els.moreMenu.addEventListener('click', async (e) => {
  const btn = e.target.closest('button[data-action]');
  if (!btn) return;
  closeMoreMenu();
  if (btn.dataset.action === 'info') showDocumentInfo();
  else if (btn.dataset.action === 'fullscreen') toggleFullscreen();
  else if (btn.dataset.action === 'print') printDocument();
  else if (btn.dataset.action === 'share') shareDocument();
});

async function showDocumentInfo() {
  if (!state.pdfDoc || !state.fileMeta) return;
  const sizeMb = (state.fileMeta.size / (1024 * 1024)).toFixed(2);
  showError(`${state.fileMeta.name} · ${state.totalPages} pages · ${sizeMb} MB`);
}

function toggleFullscreen() {
  if (!document.fullscreenElement) {
    document.documentElement.requestFullscreen?.().catch(() => {});
  } else {
    document.exitFullscreen?.().catch(() => {});
  }
}

function printDocument() {
  window.print();
}

async function shareDocument() {
  if (!navigator.share || !state.currentFile) return;
  try {
    await navigator.share({ files: [state.currentFile], title: state.fileMeta?.name });
  } catch {
    /* user cancelled or share failed; no-op */
  }
}

// ---------- File opening ----------

els.openBtn.addEventListener('click', () => els.fileInput.click());

els.fileInput.addEventListener('change', async () => {
  const file = els.fileInput.files?.[0];
  if (!file) return;
  await loadFile(file);
  els.fileInput.value = '';
});

async function loadFile(file) {
  state.currentFile = file;
  const arrayBuffer = await file.arrayBuffer();
  await openPdfFromArrayBuffer(arrayBuffer, { name: file.name, size: file.size });
}

['dragover', 'dragenter'].forEach((evt) =>
  els.dropzone.addEventListener(evt, (e) => {
    e.preventDefault();
    els.dropzone.classList.add('is-dragover');
  })
);
['dragleave', 'drop'].forEach((evt) =>
  els.dropzone.addEventListener(evt, () => els.dropzone.classList.remove('is-dragover'))
);
els.dropzone.addEventListener('drop', async (e) => {
  e.preventDefault();
  const file = e.dataTransfer?.files?.[0];
  if (file) await loadFile(file);
});

// Also allow dropping anywhere on the home screen.
els.home.addEventListener('dragover', (e) => e.preventDefault());
els.home.addEventListener('drop', async (e) => {
  e.preventDefault();
  const file = e.dataTransfer?.files?.[0];
  if (file) await loadFile(file);
});

els.backBtn.addEventListener('click', () => {
  closeMoreMenu();
  closeSearch();
  teardownCurrentDocument();
  showScreen(els.home);
  renderRecentList();
});

// ---------- Recent list ----------

async function renderRecentList() {
  const list = await recentStore.list().catch(() => []);
  els.recentList.innerHTML = '';
  for (const entry of list) {
    const btn = document.createElement('button');
    btn.className = 'recent-item';
    btn.type = 'button';
    btn.innerHTML = `<span class="name">${escapeHtml(entry.name)}</span><span class="page-info">p.${entry.lastPage}/${entry.totalPages}</span>`;
    btn.addEventListener('click', () => {
      showError('Reopen this file from where you saved it — the app only remembers your reading position, not the file itself.');
    });
    els.recentList.appendChild(btn);
  }
}

function escapeHtml(s) {
  const d = document.createElement('div');
  d.textContent = s;
  return d.innerHTML;
}

// ---------- Settings ----------

els.settingsBtn.addEventListener('click', openSettings);
els.sheetBackdrop.addEventListener('click', closeSettings);

function openSettings() {
  els.sheetBackdrop.hidden = false;
  els.sheet.hidden = false;
  void els.sheet.offsetWidth;
  els.sheetBackdrop.classList.add('is-open');
  els.sheet.classList.add('is-open');
}

function closeSettings() {
  els.sheetBackdrop.classList.remove('is-open');
  els.sheet.classList.remove('is-open');
  setTimeout(() => {
    els.sheetBackdrop.hidden = true;
    els.sheet.hidden = true;
  }, 180);
}

document.querySelectorAll('.segmented').forEach((group) => {
  const setting = group.dataset.setting;
  group.addEventListener('click', (e) => {
    const btn = e.target.closest('button');
    if (!btn) return;
    group.querySelectorAll('button').forEach((b) => b.setAttribute('aria-pressed', 'false'));
    btn.setAttribute('aria-pressed', 'true');
    applySetting(setting, btn.dataset.value);
  });
});

function applySetting(setting, value) {
  if (setting === 'theme') {
    state.theme = value;
    document.documentElement.dataset.theme = value === 'system' ? '' : value;
    if (value === 'system') delete document.documentElement.dataset.theme;
  } else if (setting === 'zoomMode') {
    state.zoomMode = value;
  } else if (setting === 'keepAwake') {
    state.keepAwake = value === 'on';
    toggleWakeLock(state.keepAwake);
  }
}

async function toggleWakeLock(on) {
  try {
    if (on && 'wakeLock' in navigator) {
      state.wakeLock = await navigator.wakeLock.request('screen');
    } else if (!on && state.wakeLock) {
      await state.wakeLock.release();
      state.wakeLock = null;
    }
  } catch {
    /* wake lock not available; ignore */
  }
}

// ---------- Resize ----------

window.addEventListener('resize', () => {
  if (state.pdfDoc) commitZoom();
});

// ---------- Boot ----------

async function boot() {
  registerServiceWorker();
  initInstallPrompt(els.installPill);
  renderRecentList();

  const sharedFile = await consumeSharedFile();
  if (sharedFile) {
    await loadFile(sharedFile);
    return;
  }
  const launchFile = await consumeLaunchFile();
  if (launchFile) {
    await loadFile(launchFile);
  }
}

boot();
